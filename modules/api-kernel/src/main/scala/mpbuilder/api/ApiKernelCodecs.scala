package mpbuilder.api

import com.github.plokhotnyuk.jsoniter_scala.core.*
import com.github.plokhotnyuk.jsoniter_scala.macros.{CodecMakerConfig, JsonCodecMaker}
import mpbuilder.json.JsonSupport.derived

/** JSON codecs shared by every BFF contract: all domain codecs plus the kernel's own wire types. */
object ApiKernelCodecs:
  export mpbuilder.json.DomainCodecs.given
  import mpbuilder.json.DomainCodecs.given

  given JsonValueCodec[HealthStatus]       = derived
  given JsonValueCodec[BeginUploadRequest] = derived

  // Flat objects tagged by `kind`, with the case names from the `@named` annotations (`"parts"`, `"complete"`, …).
  given JsonValueCodec[UploadInstruction] =
    JsonCodecMaker.make(
      CodecMakerConfig.withDiscriminatorFieldName(Some("kind")).withTransientDefault(false).withTransientEmpty(false)
    )
  given JsonValueCodec[UploadReceipt] =
    JsonCodecMaker.make(
      CodecMakerConfig.withDiscriminatorFieldName(Some("kind")).withTransientDefault(false).withTransientEmpty(false)
    )

  /** `{"message": …, "error": <typed error>}`. */
  given apiErrorCodec[E](using error: JsonValueCodec[E]): JsonValueCodec[ApiError[E]] =
    new JsonValueCodec[ApiError[E]]:
      def nullValue: ApiError[E]                             = null
      def encodeValue(x: ApiError[E], out: JsonWriter): Unit =
        out.writeObjectStart()
        out.writeNonEscapedAsciiKey("message")
        out.writeVal(x.message)
        out.writeNonEscapedAsciiKey("error")
        error.encodeValue(x.error, out)
        out.writeObjectEnd()
      def decodeValue(in: JsonReader, default: ApiError[E]): ApiError[E] =
        if in.isNextToken('{') then
          var message: String = null
          var err: E          = error.nullValue
          var seenError       = false
          if !in.isNextToken('}') then
            in.rollbackToken()
            while
              val key = in.readKeyAsString()
              if key == "message" then message = in.readString(null)
              else if key == "error" then
                err = error.decodeValue(in, error.nullValue)
                seenError = true
              else in.skip()
              in.isNextToken(',')
            do ()
            if !in.isCurrentToken('}') then in.objectEndOrCommaError()
          if (message eq null) || !seenError then in.decodeError("expected the fields 'message' and 'error'")
          ApiError(message, err)
        else in.readNullOrTokenError(default, '{')
