import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Closed-loop HTTP/1.1 load generator for the backend benchmarks (docs/stack-alternatives/backend/benchmarks.md).
 *
 * <p>Each of {@code concurrency} threads sends the same request back to back for {@code seconds} over a shared,
 * keep-alive JDK {@link HttpClient}. Prints throughput, latency percentiles, non-200 answers and the average body
 * size. {@code ab} is not usable here: it speaks HTTP/1.0, which some backends don't answer.
 *
 * <p>Usage: {@code java scripts/backend-bench/Load.java <url> <concurrency> <seconds> [jsonBodyFile]} (POST when a
 * body file is given, GET otherwise).
 */
public class Load {
  public static void main(String[] args) {
    try {
      run(args);
    } catch (Throwable t) {
      t.printStackTrace();
    } finally {
      System.exit(0); // the client's executor threads would keep the JVM alive
    }
  }

  static void run(String[] args) throws Exception {
    String url = args[0];
    int concurrency = Integer.parseInt(args[1]);
    int seconds = Integer.parseInt(args[2]);
    byte[] body = args.length > 3 ? Files.readAllBytes(Path.of(args[3])) : null;

    HttpClient client =
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .executor(Executors.newFixedThreadPool(4))
            .build();
    HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).header("Accept", "application/json");
    HttpRequest request =
        body == null
            ? builder.GET().build()
            : builder
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();

    long end = System.nanoTime() + seconds * 1_000_000_000L;
    List<long[]> latencies = Collections.synchronizedList(new ArrayList<>());
    AtomicLong errors = new AtomicLong();
    AtomicLong bytes = new AtomicLong();
    Thread[] threads = new Thread[concurrency];
    for (int i = 0; i < concurrency; i++) {
      threads[i] =
          Thread.ofPlatform()
              .start(
                  () -> {
                    long[] own = new long[4_000_000];
                    int n = 0;
                    while (System.nanoTime() < end && n < own.length) {
                      long start = System.nanoTime();
                      try {
                        HttpResponse<byte[]> response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
                        if (response.statusCode() != 200) errors.incrementAndGet();
                        bytes.addAndGet(response.body().length);
                      } catch (Exception e) {
                        errors.incrementAndGet();
                      }
                      own[n++] = System.nanoTime() - start;
                    }
                    latencies.add(Arrays.copyOf(own, n));
                  });
    }
    long started = System.nanoTime();
    for (Thread t : threads) t.join();
    double elapsed = (System.nanoTime() - started) / 1e9;

    long[] all = latencies.stream().flatMapToLong(Arrays::stream).sorted().toArray();
    if (all.length == 0) {
      System.out.println("no requests completed");
      return;
    }
    System.out.printf(
        "n=%d rps=%.0f p50=%.2fms p90=%.2fms p99=%.2fms max=%.2fms non200=%d avgBytes=%d%n",
        all.length,
        all.length / elapsed,
        percentile(all, 500),
        percentile(all, 900),
        percentile(all, 990),
        all[all.length - 1] / 1e6,
        errors.get(),
        bytes.get() / all.length);
  }

  /** The value at {@code perMille}/1000 of the sorted latencies, in milliseconds. */
  static double percentile(long[] sorted, int perMille) {
    int index = (int) Math.min(sorted.length - 1, (long) sorted.length * perMille / 1000);
    return sorted[index] / 1e6;
  }
}
