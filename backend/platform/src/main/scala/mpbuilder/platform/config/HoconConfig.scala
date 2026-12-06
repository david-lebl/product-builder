package mpbuilder.platform
package config

import com.typesafe.config.*
import kyo.*

import scala.jdk.CollectionConverters.*

/** Loads HOCON configuration (`application.conf` / `-Dconfig.file=...` / `${?ENV_VAR}`) and decodes it
  * into strongly-typed Scala 3 case classes using `kyo-schema-json`.
  *
  * Before handing the rendered JSON to `Json.decode`, [[normalize]] applies schema-guided coercions for
  * values coming from environment variables (which HOCON always receives as strings):
  *   - numeric and boolean strings (`"8080"`, `"true"`) are coerced to JSON numbers/booleans when the target
  *     schema expects a number/boolean;
  *   - blank strings (`""` / `"   "`, common with Docker Compose `${VAR:-}` defaults) become `null` for
  *     `Option[A]` fields;
  *   - comma-separated strings (`"@a.cz, @b.cz"`) become JSON arrays for collection fields.
  */
object HoconConfig:

  /** Loads the standard Typesafe Config stack (`application.conf`, system properties, `-Dconfig.file`,
    * `${?ENV_VAR}`) and decodes the root or sub-section at `path`.
    */
  def load[A](path: String = "")(using schema: Schema[A], frame: Frame): A < (Sync & Abort[String]) =
    Abort
      .catching[ConfigException](Sync.defer(ConfigFactory.load()))
      .mapAbort(e => s"Configuration load failed: ${e.getMessage}")
      .flatMap(cfg => fromConfig[A](cfg, path))

  /** Parses a HOCON string, resolves substitutions against `env` (isolated from process `sys.env`),
    * and decodes the root or sub-section at `path`. Primarily for deterministic tests.
    */
  def fromString[A](
      hocon: String,
      env: Map[String, String] = Map.empty,
      path: String = "",
  )(using schema: Schema[A], frame: Frame): A < Abort[String] =
    val parsed =
      try
        val raw      = ConfigFactory.parseString(hocon)
        val envCfg   = ConfigFactory.parseMap(env.asJava)
        val opts     = ConfigResolveOptions.defaults().setUseSystemEnvironment(false)
        val resolved = raw.withFallback(envCfg).resolve(opts)
        val scoped   =
          if path.nonEmpty then resolved
          else
            val allowed = raw.root().keySet().asScala
            val filtered = resolved.root().entrySet().asScala.collect {
              case e if allowed.contains(e.getKey) => e.getKey -> e.getValue
            }.toMap.asJava
            ConfigFactory.parseMap(filtered)
        Right(scoped)
      catch
        case e: ConfigException => Left(s"Configuration parse failed: ${e.getMessage}")
    parsed match
      case Left(err)  => Abort.fail(err)
      case Right(cfg) => fromConfig[A](cfg, path)

  /** Decodes a resolved Typesafe [[Config]] (or its sub-section at `path`) via `kyo-schema-json`. */
  def fromConfig[A](config: Config, path: String = "")(using schema: Schema[A], frame: Frame): A < Abort[String] =
    val rootResult: Either[String, ConfigValue] =
      if path.isEmpty then Right(config.root())
      else if !config.hasPath(path) then Left(s"Missing configuration section '$path'")
      else
        try Right(config.getConfig(path).root())
        catch case e: ConfigException => Left(s"Invalid configuration section '$path': ${e.getMessage}")

    rootResult match
      case Left(err) => Abort.fail(err)
      case Right(root) =>
        val normalized = normalize(root, schema.structure)
        val json       = normalized.render(ConfigRenderOptions.concise())
        Json.decode[A](json).toEither match
          case Right(value) =>
            val violations = schema.validate(value)
            if violations.isEmpty then value
            else
              val prefix = if path.isEmpty then "Configuration" else s"Configuration '$path'"
              Abort.fail(s"$prefix validation failed: ${violations.map(_.getMessage).mkString("; ")}")
          case Left(err) =>
            val prefix = if path.isEmpty then "Configuration" else s"Configuration '$path'"
            Abort.fail(s"$prefix validation failed: ${Option(err.getMessage).getOrElse(err.toString)}")

  private def normalize(value: ConfigValue, tpe: Structure.Type): ConfigValue =
    tpe match
      case Structure.Type.Optional(_, _, inner) =>
        value.valueType() match
          case ConfigValueType.NULL => value
          case ConfigValueType.STRING if value.unwrapped().asInstanceOf[String].trim.isEmpty =>
            ConfigValueFactory.fromAnyRef(null)
          case _ => normalize(value, inner)

      case Structure.Type.Primitive(kind, _) =>
        if value.valueType() != ConfigValueType.STRING then value
        else
          val raw = value.unwrapped().asInstanceOf[String].trim
          kind match
            case Structure.PrimitiveKind.Int | Structure.PrimitiveKind.Short | Structure.PrimitiveKind.Byte =>
              raw.toIntOption.fold(value)(n => ConfigValueFactory.fromAnyRef(Int.box(n)))
            case Structure.PrimitiveKind.Long =>
              raw.toLongOption.fold(value)(n => ConfigValueFactory.fromAnyRef(Long.box(n)))
            case Structure.PrimitiveKind.Double | Structure.PrimitiveKind.Float =>
              raw.toDoubleOption.fold(value)(n => ConfigValueFactory.fromAnyRef(Double.box(n)))
            case Structure.PrimitiveKind.BigInt =>
              scala.util.Try(BigInt(raw)).toOption.fold(value)(n => ConfigValueFactory.fromAnyRef(n.bigInteger))
            case Structure.PrimitiveKind.BigDecimal =>
              scala.util.Try(BigDecimal(raw)).toOption.fold(value)(n => ConfigValueFactory.fromAnyRef(n.bigDecimal))
            case Structure.PrimitiveKind.Boolean =>
              raw.toLowerCase match
                case "true" | "yes" | "1"  => ConfigValueFactory.fromAnyRef(Boolean.box(true))
                case "false" | "no" | "0"  => ConfigValueFactory.fromAnyRef(Boolean.box(false))
                case _                     => value
            case _ => value

      case Structure.Type.Collection(_, _, elemType) =>
        value.valueType() match
          case ConfigValueType.STRING =>
            val items = value
              .unwrapped()
              .asInstanceOf[String]
              .split(',')
              .iterator
              .map(_.trim)
              .filter(_.nonEmpty)
              .map(s => normalize(ConfigValueFactory.fromAnyRef(s), elemType))
              .toList
            ConfigValueFactory.fromIterable(items.asJava)
          case ConfigValueType.LIST =>
            val list  = value.asInstanceOf[ConfigList]
            val items = list.asScala.map(elem => normalize(elem, elemType)).toList
            ConfigValueFactory.fromIterable(items.asJava)
          case _ => value

      case Structure.Type.Product(_, _, _, fields, _) =>
        if value.valueType() != ConfigValueType.OBJECT then value
        else
          val obj      = value.asInstanceOf[ConfigObject]
          val fieldMap = fields.iterator.map(f => f.name -> f).toMap
          val updated  = new java.util.LinkedHashMap[String, ConfigValue]()
          obj.entrySet().asScala.foreach { entry =>
            val k = entry.getKey
            val v = entry.getValue
            fieldMap.get(k) match
              case Some(field) =>
                val norm =
                  if field.optional && v.valueType() == ConfigValueType.STRING && v.unwrapped().asInstanceOf[String].trim.isEmpty then
                    ConfigValueFactory.fromAnyRef(null)
                  else normalize(v, field.fieldType)
                updated.put(k, norm)
              case None =>
                updated.put(k, v)
          }
          ConfigValueFactory.fromMap(updated)

      case Structure.Type.Mapping(_, _, _, valType) =>
        if value.valueType() != ConfigValueType.OBJECT then value
        else
          val obj     = value.asInstanceOf[ConfigObject]
          val updated = new java.util.LinkedHashMap[String, ConfigValue]()
          obj.entrySet().asScala.foreach { entry =>
            updated.put(entry.getKey, normalize(entry.getValue, valType))
          }
          ConfigValueFactory.fromMap(updated)

      case _ => value
