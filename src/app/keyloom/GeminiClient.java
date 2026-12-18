package app.keyloom;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import javax.net.ssl.HttpsURLConnection;

/** One explicit generation request. No chat history, automatic retries or key changes. */
final class GeminiClient {
    static final String DEFAULT_MODEL = "gemini-flash-latest";
    static final int MAX_OUTPUT_TOKENS = 32768;
    private static final String BASE = "https://generativelanguage.googleapis.com/v1beta/models/";
    private static final String INSTRUCTION = "Write a single, complete, editor-ready source "
            + "snippet for the requested task. Use concise, straightforward, idiomatic code and "
            + "natural, domain-specific names a thoughtful developer would choose; follow the "
            + "language and project conventions, and avoid generic placeholders or needless "
            + "abstraction. When Kenyan context genuinely fits the task, use plausible local names, "
            + "places, or details naturally; do not force local references into unrelated code. "
            + "Follow explicit naming and API constraints in the request. Where the language allows "
            + "comments, include a short AI-assisted with Gemini comment, preserving any required "
            + "first line. Return only code, no Markdown fences or surrounding explanation. Use "
            + "printable US ASCII, line breaks and spaces for indentation.";

    static final class Problem extends Exception {
        private static final long serialVersionUID = 1L;
        Problem(String message) { super(message); }
    }

    private volatile HttpsURLConnection connection;
    private volatile boolean cancelled;

    static boolean validModel(String model) {
        return model != null && model.matches("gemini-[a-zA-Z0-9][a-zA-Z0-9_.-]{0,99}");
    }

    static boolean validKey(String key) {
        return key != null && key.matches("[a-zA-Z0-9_.-]{12,512}");
    }

    void cancel() {
        cancelled = true;
        HttpsURLConnection pending = connection;
        if (pending != null) new Thread(pending::disconnect, "Cancel generation").start();
    }

    String generate(String key, String model, String prompt) throws Problem, IOException, JSONException {
        if (!validKey(key) || !validModel(model)) throw new Problem("Check your Gemini key and model ID.");
        byte[] body = requestBody(prompt).getBytes(StandardCharsets.UTF_8);
        URL url = new URL(BASE + model + ":generateContent");
        HttpsURLConnection http = (HttpsURLConnection) url.openConnection();
        connection = http;
        try {
            if (cancelled) throw new IOException();
            http.setConnectTimeout(15000);
            http.setReadTimeout(300000);
            http.setInstanceFollowRedirects(false);
            http.setUseCaches(false);
            http.setRequestMethod("POST");
            http.setDoOutput(true);
            http.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            http.setRequestProperty("x-goog-api-key", key);
            http.setFixedLengthStreamingMode(body.length);
            try (OutputStream stream = http.getOutputStream()) {
                stream.write(body);
            }
            int status = http.getResponseCode();
            if (status != 200) throw httpError(status, http.getHeaderField("Retry-After"));
            try (InputStream input = http.getInputStream()) {
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int read;
                while ((read = input.read(chunk)) != -1) {
                    if (cancelled) throw new IOException();
                    if (buffer.size() + read > 1024 * 1024) {
                        throw new Problem("Response too large. Request a smaller snippet.");
                    }
                    buffer.write(chunk, 0, read);
                }
                return parse(buffer.toString("UTF-8"));
            }
        } finally {
            connection = null;
            http.disconnect();
        }
    }

    static String requestBody(String prompt) throws JSONException {
        JSONObject instructions = new JSONObject().put("parts", parts(INSTRUCTION));
        JSONObject user = new JSONObject().put("role", "user").put("parts", parts(prompt));
        return new JSONObject()
                .put("systemInstruction", instructions)
                .put("contents", new JSONArray().put(user))
                .put("generationConfig", new JSONObject().put("maxOutputTokens", MAX_OUTPUT_TOKENS))
                .toString();
    }

    private static JSONArray parts(String text) throws JSONException {
        return new JSONArray().put(new JSONObject().put("text", text));
    }

    static String parse(String response) throws JSONException, Problem {
        JSONArray candidates = new JSONObject(response).optJSONArray("candidates");
        JSONObject choice = candidates == null ? null : candidates.optJSONObject(0);
        if (choice == null) throw new Problem("Gemini returned no draft. Try a different prompt.");
        String finish = choice.optString("finishReason");
        if ("MAX_TOKENS".equals(finish)) {
            throw new Problem("Gemini ran out of room. Ask for a shorter function or example.");
        }
        if (!"STOP".equals(finish)) throw new Problem("Gemini did not complete the draft. Try another prompt.");
        JSONArray parts = choice.getJSONObject("content").getJSONArray("parts");
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject part = parts.getJSONObject(i);
            if (!part.optBoolean("thought", false) && part.opt("text") instanceof String) {
                text.append(part.getString("text"));
            }
        }
        String code = CodeDraft.fromGemini(text.toString());
        if (code.trim().isEmpty()) throw new Problem("No code was returned. Try a more specific prompt.");
        if (code.length() > CodeDraft.LIMIT) throw new Problem("Code too long. Ask for a smaller snippet.");
        return code;
    }

    // Never expose the server's response body, the key or the prompt in an error message.
    static Problem httpError(int status, String retryAfter) {
        switch (status) {
            case 400: return new Problem("Gemini rejected the request. Check the prompt, key and model.");
            case 401:
            case 403: return new Problem("Access denied. Check your Gemini API key and project permissions.");
            case 404: return new Problem("Model not found. Enter an available Gemini model ID in key settings.");
            case 429:
                String wait = retryAfter != null && retryAfter.matches("[0-9]{1,7}")
                        ? "Wait " + retryAfter + " seconds before retrying." : "Wait for your quota to reset.";
                return new Problem("Gemini rate limit reached. " + wait);
            default: return new Problem("Gemini is unavailable (HTTP " + status + "). Try again later.");
        }
    }
}
