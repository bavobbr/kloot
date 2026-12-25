import dev.bavon.orbit.CloudEnvelope;
import dev.bavon.orbit.RequestWindow;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.cloud.firestore.FirestoreOptions;
import com.google.cloud.firestore.Firestore;
import java.util.regex.Pattern;
import static java.nio.charset.StandardCharsets.UTF_8;

/** FCM sends a short-lived encrypted prompt. Firestore holds one encrypted reply per watch. */
final class CloudRelay implements AutoCloseable {
    private static final Path HOME = Kloot.HOME;
    private static final Pattern FIELD = Pattern.compile("\"stringValue\"\\s*:\\s*\"([A-Za-z0-9_-]+)\"");
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
    private final String sender, device, project, uid, client, root;
    private final CloudEnvelope cipher;
    private final Login credentials = new Login();
    private Firestore database;
    final java.util.concurrent.atomic.AtomicLong lookups = new java.util.concurrent.atomic.AtomicLong();
    final java.util.concurrent.atomic.AtomicLong readyMs = new java.util.concurrent.atomic.AtomicLong(-1);
    final java.util.concurrent.atomic.AtomicLong sends = new java.util.concurrent.atomic.AtomicLong();

    // gcloud may return a previously issued token. Renew periodically and on HTTP 401.
    private final class Login extends GoogleCredentials {
        @Override public AccessToken refreshAccessToken() throws IOException {
            try {
                return new AccessToken(accessToken(),new Date(System.currentTimeMillis()+Duration.ofMinutes(20).toMillis()));
            } catch (Exception ex) {
                if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
                throw new IOException("Google login unavailable",ex);
            }
        }
        synchronized String bearer(String rejected) throws IOException {
            if (rejected!=null && getAccessToken()!=null && rejected.equals(getAccessToken().getTokenValue())) refresh();
            else refreshIfExpired();
            return getAccessToken().getTokenValue();
        }
    }

    CloudRelay() throws Exception {
        var properties = new Properties();
        try (var in = Files.newInputStream(HOME.resolve("client.properties"))) { properties.load(in); }
        project = properties.getProperty("project_id");
        uid = properties.getProperty("uid");
        client = properties.getProperty("client");
        if (!client.matches("[a-f0-9]{32}")) throw new IOException("Invalid computer ID");
        if (!project.matches("[a-z][a-z0-9-]{4,28}[a-z0-9]") || !uid.matches("[a-zA-Z0-9_-]{10,128}"))
            throw new IOException("Invalid Kloot registration");
        sender = "https://fcm.googleapis.com/v1/projects/"+project+"/messages:send";
        root = "watches/"+uid+"/clients/"+client;
        device = "https://firestore.googleapis.com/v1/projects/"+project+"/databases/(default)/documents/"+root;
        cipher = new CloudEnvelope(properties.getProperty("key"));
    }

    private synchronized Firestore database() {
        if (database==null) database=FirestoreOptions.newBuilder().setProjectId(project)
            .setCredentials(credentials).setQuotaProjectId(project).build().getService();
        return database;
    }

    void warm() throws Exception {
        credentials.bearer(null);
        // A read of the client registration opens the SDK channel. Discard its contents.
        if (!database().document(root).get().get(15,TimeUnit.SECONDS).exists())
            throw new IOException("Missing registration");
        watchToken();
    }

    @Override public synchronized void close() throws Exception {
        if (database!=null) database.close();
        http.close();
    }

    private String accessToken() throws Exception {
        var executable=Path.of(Files.readString(HOME.resolve("gcloud.path")).trim());
        if (!executable.isAbsolute() || !Files.isRegularFile(executable)) throw new IOException("Missing gcloud");
        // Never fall back to the operator's administrative token.
        String identity = "kloot-relay@" + project + ".iam.gserviceaccount.com";
        Process proc = new ProcessBuilder(executable.toString(),"auth","print-access-token","--quiet",
                "--impersonate-service-account=" + identity)
            .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            if (!proc.waitFor(16,TimeUnit.SECONDS) || proc.exitValue()!=0)
                throw new IOException("Check gcloud login");
            String token = new String(proc.getInputStream().readAllBytes(),UTF_8).trim();
            if (token.length()<30 || token.contains("\n")) throw new IOException("Missing Google login");
            return token;
        } finally { if (proc.isAlive()) proc.destroyForcibly(); }
    }

    private String request(String url, String json) throws Exception {
        return request(url,json,null);
    }
    private String request(String url,String json,String rejected) throws Exception {
        String oauth=credentials.bearer(rejected);
        var req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(18))
            .header("Authorization","Bearer "+oauth)
            .header("X-Goog-User-Project",project);
        if (json!=null) req.header("Content-Type","application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json));
        var response = http.send(req.build(),HttpResponse.BodyHandlers.ofString());
        int code = response.statusCode();
        if (code==401 && rejected==null) return request(url,json,oauth);
        if (code!=200) throw new IOException((json==null ? "Firestore" : "FCM")+" returned HTTP "+code);
        if (json!=null) return "";
        var field = FIELD.matcher(response.body());
        if (!field.find()) throw new IOException("Missing encrypted field");
        return field.group(1);
    }

    static String decision(CloudEnvelope cipher, String sealed, String id, long expires, long now) throws Exception {
        if (now >= expires || sealed.isEmpty()) return "";
        String value = cipher.open("reply", sealed);
        if (value.startsWith(id+"|pick-")) {
            String action=value.substring(id.length()+1);
            return action.matches("pick-[0-9]{1,3}") ? action : "";
        }
        for (String action : List.of("accept","defer","allow-once","deny"))
            if (value.equals(id+"|"+action)) return action;
        return "";
    }

    private String watchToken() throws Exception {
        lookups.incrementAndGet();
        String token = cipher.open("token",request(device,null));
        if (!token.matches("[A-Za-z0-9_.:-]{30,2048}")) throw new IOException("Invalid watch token");
        return token;
    }

    void dismiss(String id) throws Exception {
        String token = watchToken();
        // A dismissal can arrive before a delayed prompt, even after a config edit.
        deliver(token,"dismiss",cipher.seal("dismiss",id+"|"+(System.currentTimeMillis()+RequestWindow.MAX.toMillis())),
            RequestWindow.MAX);
    }

    String send(String message, Path marker, String id, boolean command) throws Exception {
        return send(message,marker,id,command,null);
    }

    String send(String message, Path marker, String id, boolean command, CompletableFuture<Void> withdrawn) throws Exception {
        Duration timeout = Timeouts.read(Timeouts.FILE, command);
        long start=System.nanoTime();
        String token = watchToken();
        var db = database();
            var ready = new CompletableFuture<Void>();
            var answer = new CompletableFuture<String>();
            if (withdrawn!=null) withdrawn.thenRun(()->answer.complete("defer"));
            var deadline = new java.util.concurrent.atomic.AtomicLong();
            var doc = db.document(root+"/replies/"+id);
            var listener = doc.addSnapshotListener((snapshot,error) -> {
                if (error != null) {
                    ready.completeExceptionally(error);
                    answer.completeExceptionally(error);
                    return;
                }
                if (ready.complete(null)) {
                    if (snapshot != null && snapshot.exists()) answer.complete("unavailable");
                    return;
                }
                if (snapshot == null || !snapshot.exists()) return;
                try {
                    String action = decision(cipher, snapshot.getString("sealed"), id,
                        deadline.get(), System.currentTimeMillis());
                    if (!action.isEmpty()) answer.complete(action);
                } catch (Exception invalid) {
                    // Unauthenticated or malformed data cannot answer a question.
                }
            });
            try (WatchService changes = marker == null ? null : HOME.getFileSystem().newWatchService()) {
                if (marker != null) {
                    HOME.register(changes, StandardWatchEventKinds.ENTRY_DELETE);
                    Thread.startVirtualThread(() -> {
                        try {
                            while (Files.exists(marker)) {
                                WatchKey event = changes.take();
                                event.pollEvents();
                                if (!event.reset()) break;
                            }
                            answer.complete("defer");
                        } catch (ClosedWatchServiceException ignored) {
                        } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
                    });
                }
                ready.get(12,TimeUnit.SECONDS);
                if (answer.isDone() || (marker != null && !Files.exists(marker))) return "unavailable";
                long expires = System.currentTimeMillis()+timeout.toMillis();
                deadline.set(expires);
                readyMs.set(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start));
                push(message, token, id, expires, timeout, withdrawn!=null);
                sends.incrementAndGet();
                String result = answer.get(Math.max(0,expires-System.currentTimeMillis()),TimeUnit.MILLISECONDS);
                return System.currentTimeMillis() < expires ? result : "timeout";
            } catch (TimeoutException expired) {
                return "timeout";
            } finally {
                listener.remove();
                if (answer.isDone() && !answer.isCompletedExceptionally()) {
                    try { doc.delete().get(2,TimeUnit.SECONDS); } catch (Exception ignored) { }
                }
            }
    }

    private void push(String message, String token, String id, long expires, Duration timeout, boolean wrap) throws Exception {
        String packet = cipher.seal("question",id+"|"+expires+"|"+message);
        deliver(token,wrap?"wrapUp":"kloot",packet,timeout);
    }

    private void deliver(String token, String field, String packet, Duration timeout) throws Exception {
        if (packet.length()>3500) throw new IOException("Question too large");
        String json = """
            {"message":{"token":"%s","data":{"client":"%s","%s":"%s"},
             "android":{"priority":"HIGH","ttl":"%ds","restricted_package_name":"dev.bavon.orbit"}}}
            """.formatted(token,client,field,packet,timeout.toSeconds());
        request(sender,json);
    }
}
