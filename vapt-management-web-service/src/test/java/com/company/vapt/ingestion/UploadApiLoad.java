package com.company.vapt.ingestion;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Loopback HTTP load using separate, scoped USER sessions in a disposable integration test. */
final class UploadApiLoad implements AutoCloseable {
    private static final int USER_COUNT = 100;
    private static final Duration THINK_TIME = Duration.ofSeconds(Integer.getInteger("vapt.load.pause-seconds",6));
    private static final boolean MIXED = Boolean.getBoolean("vapt.validate.mixed");
    private static final int P95_LIMIT = Integer.getInteger("vapt.load.p95-ms",1000);
    private static final String REPORT = "/api/reports/internal-va";
    private static final List<String> PATHS = List.of(
            "/api/auth/me", REPORT + "/data?size=25", REPORT + "/dashboard/summary",
            REPORT + "/comments/ips?size=50", REPORT + "/comments/ips/summary",
            "/api/reports/executive/exports/snapshot");
    private static final int[] MIX = MIXED ? new int[]{0,1,3,4,1,2} : new int[]{0,1,0,2,1,0};
    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build();
    private final List<AssertionError> failures = new ArrayList<>();
    private final URI baseUri;
    private final List<String> sessions = new ArrayList<>(USER_COUNT);

    UploadApiLoad(int port) {
        baseUri = URI.create("http://127.0.0.1:" + port);
    }

    void loginUsers(JdbcTemplate jdbc, PasswordEncoder encoder) throws Exception {
        String password = java.util.UUID.randomUUID().toString();
        jdbc.update("""
                insert into app_user(email,password_hash,full_name,role,status,created_at,updated_at)
                select 'load-'||i||'@example.test', ?, 'Load user '||i, 'USER', 'ACTIVE', now(), now()
                from generate_series(1, 100) i
                """, encoder.encode(password));
        jdbc.update("""
                insert into user_scope(user_id, application_name, created_at)
                select id, 'TransUnion Portal', now() from app_user where email like 'load-%@example.test'
                """);
        if (MIXED) jdbc.update("""
                update app_user set role='EXECUTIVE' where email in
                (select 'load-'||i||'@example.test' from generate_series(10,100,10) i)
                """);
        for (int i = 1; i <= USER_COUNT; i++) {
            String json = """
                    {"email":"load-%d@example.test","password":"%s"}
                    """.formatted(i, password);
            var request = HttpRequest.newBuilder(baseUri.resolve("/api/auth/login"))
                    .timeout(Duration.ofSeconds(15)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json)).build();
            var response = client.send(request, HttpResponse.BodyHandlers.discarding());
            assertEquals(200, response.statusCode(), "Synthetic login " + i);
            String cookies = String.join("; ", response.headers().allValues("Set-Cookie").stream()
                    .map(cookie -> cookie.split(";", 2)[0]).toList());
            assertFalse(cookies.isBlank(), "Login must return a session cookie");
            sessions.add(cookies);
        }
        for (String path : PATHS.subList(0,MIXED?5:3)) {
            assertEquals(200, client.send(request(path, sessions.getFirst()),
                    HttpResponse.BodyHandlers.discarding()).statusCode(), path);
        }
    }

    void sweep(int users, Duration duration) throws Exception {
        try (var window = start("published", users)) {
            Thread.sleep(duration);
        }
    }

    Window start(String phase, int users) {
        return new Window(phase, users);
    }

    private HttpRequest request(String path, String session) {
        return HttpRequest.newBuilder(baseUri.resolve(path)).header("Cookie", session)
                .timeout(Duration.ofSeconds(15)).GET().build();
    }

    @Override
    public void close() {
        client.close();
        if (!failures.isEmpty()) {
            var failure = new AssertionError("Failed load windows: " + failures.size());
            failures.forEach(failure::addSuppressed);
            throw failure;
        }
    }

    final class Window implements AutoCloseable {
        private final String phase;
        private final int users;
        private final AtomicBoolean running = new AtomicBoolean(true);
        private final java.util.concurrent.ExecutorService clients = Executors.newVirtualThreadPerTaskExecutor();
        private final List<Future<List<Sample>>> workers = new ArrayList<>();
        private final long started = System.nanoTime();

        Window(String phase, int users) {
            this.phase = phase;
            this.users = users;
            for (int i = 0; i < users; i++) {
                final int user = i;
                workers.add(clients.submit(() -> simulate(user)));
            }
        }

        private List<Sample> simulate(int user) throws InterruptedException {
            var samples = new ArrayList<Sample>();
            String session = sessions.get(user);
            Thread.sleep(Duration.ofMillis(user * 2_000L / users));
            int iteration = user;
            while (running.get()) {
                int pathIndex = MIXED && (user+1)%10==0 ? 5 : MIX[iteration++ % MIX.length];
                long start = System.nanoTime();
                int status;
                try {
                    status = client.send(request(PATHS.get(pathIndex), session),
                            HttpResponse.BodyHandlers.discarding()).statusCode();
                } catch (IOException failure) {
                    status = 0;
                }
                samples.add(new Sample(pathIndex, status, System.nanoTime() - start));
                // Allow short shutdown latency without interrupting an in-flight HTTP request.
                for (int ticks = 0; ticks < THINK_TIME.toMillis() / 100 && running.get(); ticks++) {
                    Thread.sleep(100);
                }
            }
            return samples;
        }

        @Override
        public void close() throws Exception {
            running.set(false);
            var samples = new ArrayList<Sample>();
            try (clients) {
                for (var worker : workers) samples.addAll(worker.get());
            }
            double seconds = (System.nanoTime() - started) / 1e9;
            summarize("all", samples, seconds);
            for (int i = 0; i < (MIXED?PATHS.size():3); i++) {
                final int path = i;
                summarize(PATHS.get(i), samples.stream().filter(s -> s.path == path).toList(), seconds);
            }
            try { assertHealthy(phase,samples); }
            catch (AssertionError failure) { failures.add(failure); }
        }

        private void summarize(String path, List<Sample> samples, double seconds) {
            long[] ok = samples.stream().filter(s -> s.status == 200).mapToLong(s -> s.nanos).toArray();
            Arrays.sort(ok);
            var errors = samples.stream().filter(s -> s.status != 200)
                    .collect(java.util.stream.Collectors.groupingBy(Sample::status,
                            java.util.TreeMap::new, java.util.stream.Collectors.counting()));
            System.out.printf(Locale.ROOT,
                    "API_LOAD phase=%s users=%d endpoint=%s requests=%d errors=%s elapsedSec=%.2f rps=%.2f p50Ms=%.1f p95Ms=%.1f p99Ms=%.1f%n",
                    phase, users, path, samples.size(), errors, seconds, samples.size() / seconds,
                    percentile(ok, 0.50), percentile(ok, 0.95), percentile(ok, 0.99));
        }
    }

    static void assertHealthy(String phase, List<Sample> samples) {
        assertFalse(samples.isEmpty(),phase+" returned no samples");
        long failed=samples.stream().filter(s->s.status!=200).count();
        assertEquals(0,failed,phase+" HTTP or I/O failures");
        for(int i=0;i<(MIXED?PATHS.size():3);i++){
            final int index=i;
            var times=samples.stream().filter(s->s.path==index).mapToLong(Sample::nanos).sorted().toArray();
            if(times.length==0 && !phase.equals("published"))continue;
            assertTrue(times.length>0,phase+" no samples for "+PATHS.get(i));
            double p95=percentile(times,0.95);
            assertTrue(p95<P95_LIMIT,phase+" "+PATHS.get(i)+" p95 "+p95+" ms must be below "+P95_LIMIT+" ms");
        }
    }

    private static double percentile(long[] sorted, double quantile) {
        return sorted.length == 0 ? Double.NaN : sorted[(int) Math.ceil(quantile * sorted.length) - 1] / 1e6;
    }

    record Sample(int path, int status, long nanos) { }
}
