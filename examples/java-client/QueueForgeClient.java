import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Small client example: submit one job, resubmit it with the same
 * Idempotency-Key (as a network retry would), then poll until it finishes.
 *
 * QueueForge execution is at-least-once within the retry budget, not
 * exactly-once. The stable key only makes submission safe to repeat:
 * the same key and body return the original job ID, while the same key
 * with a different task is rejected with HTTP 409.
 */
public class QueueForgeClient {

    private static final Pattern ID = Pattern.compile("\"id\"\\s*:\\s*\"?([A-Za-z0-9-]+)\"?");
    private static final Pattern STATE = Pattern.compile("\"state\"\\s*:\\s*\"([A-Z]+)\"");

    public static void main(String[] args) throws Exception {
        String base = args.length > 0 ? args[0] : "http://localhost:8080";
        // One key per logical request. Keep it stable across retries of
        // this submission; use a new key for a genuinely new job.
        String key = args.length > 1 ? args[1] : "example-" + UUID.randomUUID();
        String body = "{\"kind\":\"WORD_COUNT\",\"input\":\"three small words\","
                + "\"priority\":5,\"maxAttempts\":3}";

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();

        String firstId = submit(client, base, key, body);
        String retryId = submit(client, base, key, body);
        System.out.println("submitted job " + firstId);
        System.out.println("resubmission returned the same job: " + firstId.equals(retryId));
        if (!firstId.equals(retryId)) {
            throw new IllegalStateException("duplicate submission created a second job");
        }

        String state = pollUntilDone(client, base, firstId, Duration.ofSeconds(30));
        System.out.println("final state: " + state);
        if (!"SUCCEEDED".equals(state)) {
            System.exit(1);
        }
    }

    private static String submit(HttpClient client, String base, String key, String body)
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/api/jobs"))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", key)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        requireSuccess(response, "submit");
        return extract(ID, response.body(), "id");
    }

    private static String pollUntilDone(HttpClient client, String base, String id, Duration deadline)
            throws IOException, InterruptedException {
        Instant end = Instant.now().plus(deadline);
        while (true) {
            HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/api/jobs/" + id))
                    .timeout(Duration.ofSeconds(5))
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            requireSuccess(response, "poll");
            String state = extract(STATE, response.body(), "state");
            System.out.println("job " + id + " is " + state);
            if ("SUCCEEDED".equals(state) || "DEAD".equals(state)) {
                System.out.println(response.body());
                return state;
            }
            if (Instant.now().isAfter(end)) {
                throw new IllegalStateException("timed out waiting for job " + id + ", last state " + state);
            }
            Thread.sleep(500);
        }
    }

    private static void requireSuccess(HttpResponse<String> response, String step) {
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException(step + " failed with HTTP "
                    + response.statusCode() + ": " + response.body());
        }
    }

    private static String extract(Pattern pattern, String json, String field) {
        Matcher matcher = pattern.matcher(json);
        if (!matcher.find()) {
            throw new IllegalStateException("no " + field + " in response: " + json);
        }
        return matcher.group(1);
    }
}
