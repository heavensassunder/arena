package app.keyloom;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Plain JVM tests; no Android SDK, keyboard app, API key or test library required. */
public final class CoreTest {
    public static void main(String[] args) throws Exception {
        drafts();
        complete();
        stopAndFailure();
        pauseAndResume();
        System.out.println("Passed: draft preflight, character pacing, stop, failure, pause/resume");
    }

    private static void drafts() {
        assert CodeDraft.fromGemini("```py\r\ndef f():\r\n\treturn 1\r\n```\n")
                .equals("def f():\n    return 1");
        assert CodeDraft.fromGemini("   value = '```'\n").equals("   value = '```'");
        assert CodeDraft.forTyping("x\ry\n\n").equals("x\ny");
        assert CodeDraft.lines("") == 0 && CodeDraft.lines("x\ny") == 2;
        assert CodeDraft.unsupportedIndex("x\u001b") == 1;
        assert CodeDraft.unsupportedIndex("🙂") == 0;
        assert CodeDraft.unsupportedIndex("print('ok')\n") == -1;
        for (String text : new String[]{"", "  ", "ok\n", "ok\u001b", "x\b", "a\tb", "x\u00a0", "ok…",
                new String(new char[CodeDraft.LIMIT + 1]).replace('\0', 'x')}) {
            try {
                new TypingSession(text, 5, c -> true, s -> {});
                throw new AssertionError("Unreviewed input was accepted");
            } catch (IllegalArgumentException expected) { /* rejected before any output */ }
        }
    }

    private static void complete() {
        List<Character> chars = new ArrayList<>();
        List<Integer> delays = new ArrayList<>();
        String text = "A a\n{}";
        TypingSession t = new TypingSession(text, 5, c -> { chars.add(c); return true; }, s -> {}, delays::add);
        t.run();
        assert t.phase() == TypingSession.Phase.COMPLETE;
        assert chars.size() == text.length() && t.sent() == text.length();
        assert chars.equals(asCharacters(text));
        assert delays.equals(Arrays.asList(1000, 1000, 1000, 200, 200, 200, 200, 200));
    }

    private static List<Character> asCharacters(String text) {
        List<Character> result = new ArrayList<>();
        for (int i = 0; i < text.length(); i++) result.add(text.charAt(i));
        return result;
    }

    private static void stopAndFailure() {
        List<Character> chars = new ArrayList<>();
        TypingSession countdown = new TypingSession("abc", 6, c -> { chars.add(c); return true; },
                TypingSession::stop, ms -> {});
        countdown.run();
        assert chars.isEmpty() && countdown.phase() == TypingSession.Phase.STOPPED;

        TypingSession[] job = new TypingSession[1];
        job[0] = new TypingSession("ABC", 5, c -> { chars.add(c); return true; }, s -> {}, ms -> {
            if (ms == 200) job[0].stop();
        });
        job[0].run();
        assert chars.size() == 1 && job[0].phase() == TypingSession.Phase.STOPPED;
        chars.clear();
        TypingSession failure = new TypingSession("foo", 5, c -> {
            chars.add(c);
            return chars.size() != 2;
        }, s -> {}, ms -> {});
        failure.run();
        assert failure.phase() == TypingSession.Phase.FAILED && failure.sent() == 1;
        assert chars.equals(Arrays.asList('f', 'o'));
    }

    private static void pauseAndResume() throws Exception {
        for (boolean resume : new boolean[]{false, true}) {
            CountDownLatch paused = new CountDownLatch(1);
            TypingSession t = new TypingSession("abc", 6, c -> true, s -> {
                if (s.sent() == 1 && s.phase() == TypingSession.Phase.TYPING) {
                    s.togglePause();
                    paused.countDown();
                }
            }, ms -> {});
            Thread worker = new Thread(t);
            worker.setDaemon(true);
            worker.start();
            assert paused.await(2, TimeUnit.SECONDS);
            assert t.sent() == 1 && t.phase() == TypingSession.Phase.PAUSED;
            if (resume) t.togglePause(); else t.stop();
            worker.join(2000);
            assert !worker.isAlive() && t.sent() == (resume ? 3 : 1);
            assert t.phase() == (resume ? TypingSession.Phase.COMPLETE : TypingSession.Phase.STOPPED);
        }
    }
}
