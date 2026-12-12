// Backend benchmark tooling (alternatives/benchmarks.md) — a scala-cli project, run it from the repository root:
//
//   scala-cli run scripts/backend-bench -- <command> …   (no arguments prints the usage)
//
// `load` drives the server with Gatling (Java DSL: the Gatling engine is Scala 2.13, its Java API is plain Java and
// works from Scala 3); `start` and `upload` only need the JDK HTTP client.

//> using scala 3.9.0
//> using jvm temurin:25.0.1
//> using dep io.gatling.highcharts:gatling-charts-highcharts:3.16.1
//> using dep io.gatling:gatling-app:3.16.1
//> using dep io.gatling:gatling-http-java:3.16.1
//> using dep org.hdrhistogram:HdrHistogram:2.2.2
//> using dep com.lihaoyi::ujson:4.4.3
//> using resourceDir resources
//> using mainClass mpbuilder.bench.Bench
//> using javaOpt -Xmx2g --sun-misc-unsafe-memory-access=allow --enable-native-access=ALL-UNNAMED
// Gatling's stats writer reads String internals (its own launchers pass the same flag).
//> using javaOpt --add-opens=java.base/java.lang=ALL-UNNAMED
