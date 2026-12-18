package app.keyloom;

import org.json.JSONArray;
import org.json.JSONObject;

/** Fixture tests using a real org.json implementation, never a live account. */
public final class GeminiTest {
    public static void main(String[] args) throws Exception {
        assert GeminiClient.validModel(GeminiClient.DEFAULT_MODEL);
        assert !GeminiClient.validModel(null);
        assert !GeminiClient.validModel("gemini-model?key=other");
        assert !GeminiClient.validModel("gemini-test/elsewhere");
        assert !GeminiClient.validKey("sample-1234567\r\nAnother: header");

        String prompt = "Print the string \"hello\"\nusing a function";
        JSONObject request = new JSONObject(GeminiClient.requestBody(prompt));
        JSONArray messages = request.getJSONArray("contents");
        assert messages.length() == 1;
        assert messages.getJSONObject(0).getString("role").equals("user");
        assert messages.getJSONObject(0).getJSONArray("parts").getJSONObject(0)
                .getString("text").equals(prompt);
        assert request.getJSONObject("generationConfig").getInt("maxOutputTokens")
                == GeminiClient.MAX_OUTPUT_TOKENS;
        String instruction = request.getJSONObject("systemInstruction").getJSONArray("parts")
                .getJSONObject(0).getString("text");
        assert instruction.contains("natural, domain-specific names");
        assert instruction.contains("When Kenyan context genuinely fits");
        assert instruction.contains("do not force local references");
        assert instruction.contains("AI-assisted with Gemini");

        JSONArray pieces = new JSONArray()
                .put(new JSONObject().put("thought", true).put("text", "Not part of the draft"))
                .put(new JSONObject().put("text", "```python\r\ndef hello():\r\n"))
                .put(new JSONObject().put("text", "\tprint('hello')\r\n```"));
        JSONObject candidate = new JSONObject().put("finishReason", "STOP")
                .put("content", new JSONObject().put("parts", pieces));
        JSONObject result = new JSONObject().put("candidates", new JSONArray().put(candidate));
        assert GeminiClient.parse(result.toString()).equals("def hello():\n    print('hello')");
        for (String reason : new String[]{"MAX_TOKENS", "SAFETY", "OTHER", ""}) {
            candidate.put("finishReason", reason);
            rejected(result.toString());
        }
        rejected("{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}");
        rejected("{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[]}}]}");
        assert GeminiClient.httpError(429, "21").getMessage().contains("21 seconds");
        assert !GeminiClient.httpError(429, "invalid-data").getMessage().contains("invalid-data");
        System.out.println("Passed: Gemini request, response, blocked/truncated content and quota handling");
    }

    private static void rejected(String response) throws Exception {
        try {
            GeminiClient.parse(response);
            throw new AssertionError("Accepted invalid generation");
        } catch (GeminiClient.Problem expected) { /* no partial draft */ }
    }
}
