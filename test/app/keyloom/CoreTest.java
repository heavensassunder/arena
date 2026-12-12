package app.keyloom;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Plain JVM tests; no Android SDK, Bluetooth host, API key or test library required. */
public final class CoreTest {
    public static void main(String[] args) throws Exception {
        keyboard();
        drafts();
        complete();
        stopAndFailure();
        pauseAndResume();
        System.out.println("Passed: keyboard, draft preflight, timing, stop, failure, pause/resume");
    }

    private static void keyboard() {
        Set<String> unique = new HashSet<>();
        for (char ch = 0; ch < 128; ch++) {
            if (ch != '\n' && (ch < 32 || ch == 127)) {
                assert UsKeyboard.unsupportedIndex("ok" + ch) == 2;
                continue;
            }
            byte[] report = UsKeyboard.press(ch);
            assert report.length == 8;
            assert report[0] == 0 || report[0] == 2;
            assert report[1] == 0 && report[2] != 0;
            for (int i = 3; i < 8; i++) assert report[i] == 0;
            assert unique.add(Arrays.toString(report)) : ch;
        }
        assert unique.size() == 96;
        checkKey('A', 2, 0x04);
        checkKey('z', 0, 0x1d);
        checkKey('0', 0, 0x27);
        checkKey('\n', 0, 0x28);
        checkKey(' ', 0, 0x2c);
        checkKey('_', 2, 0x2d);
        checkKey('+', 2, 0x2e);
        checkKey('{', 2, 0x2f);
        checkKey('}', 2, 0x30);
        checkKey('|', 2, 0x31);
        checkKey(';', 0, 0x33);
        checkKey('"', 2, 0x34);
        checkKey('`', 0, 0x35);
        checkKey('?', 2, 0x38);
        assert Arrays.equals(UsKeyboard.release(), new byte[8]);
        assert UsKeyboard.unsupportedIndex("x = '🙂'") == 5;
    }

    private static void checkKey(char c, int modifier, int usage) {
        byte[] data = UsKeyboard.press(c);
        assert data[0] == modifier && data[2] == usage : c;
    }

    private static void drafts() {
        assert CodeDraft.fromGemini("```py\r\ndef f():\r\n\treturn 1\r\n```\n")
                .equals("def f():\n    return 1");
        assert CodeDraft.fromGemini("   value = '```'\n").equals("   value = '```'");
        assert CodeDraft.forTyping("x\ry\n\n").equals("x\ny");
        assert CodeDraft.lines("") == 0 && CodeDraft.lines("x\ny") == 2;
        for (String text : new String[]{"", "  ", "ok\n", "ok\u001b", "x\b", "a\tb", "x\u00a0", "ok…",
                new String(new char[CodeDraft.LIMIT + 1]).replace('\0', 'x')}) {
            try {
                new TypingSession(text, 5, r -> true, s -> {});
                throw new AssertionError("Unreviewed input was accepted");
            } catch (IllegalArgumentException expected) { /* rejected before any output */ }
        }
    }

    private static void complete() {
        List<byte[]> reports = new ArrayList<>();
        List<Integer> delays = new ArrayList<>();
        String text = "AA\n()";
        TypingSession t = new TypingSession(text, 5, reports::add, s -> {}, delays::add);
        t.run();
        assert t.phase() == TypingSession.Phase.COMPLETE;
        assert reports.size() == text.length() * 2 && t.sent() == text.length();
        assert delays.subList(0, 5).equals(Arrays.asList(1000, 1000, 1000, 20, 180));
        for (int i = 0; i < text.length(); i++) {
            assert Arrays.equals(reports.get(i * 2), UsKeyboard.press(text.charAt(i)));
            assert Arrays.equals(reports.get(i * 2 + 1), UsKeyboard.release());
        }
    }

    private static void stopAndFailure() {
        List<byte[]> reports = new ArrayList<>();
        TypingSession countdown = new TypingSession("abc", 6, reports::add, TypingSession::stop, ms -> {});
        countdown.run();
        assert reports.isEmpty() && countdown.phase() == TypingSession.Phase.STOPPED;

        TypingSession[] job = new TypingSession[1];
        job[0] = new TypingSession("ABC", 5, reports::add, s -> {}, ms -> {
            if (ms == 20) job[0].stop();
        });
        job[0].run();
        assert reports.size() == 2 && Arrays.equals(reports.get(1), UsKeyboard.release());
        assert job[0].phase() == TypingSession.Phase.STOPPED;
        reports.clear();
        TypingSession failure = new TypingSession("foo", 5, r -> {
            reports.add(r);
            return reports.size() != 2;
        }, s -> {}, ms -> {});
        failure.run();
        assert failure.phase() == TypingSession.Phase.FAILED;
        assert reports.size() == 3 && Arrays.equals(reports.get(2), UsKeyboard.release());
        assert failure.sent() == 0;
        reports.clear();
        TypingSession lost = new TypingSession("foo", 5, r -> {
            reports.add(r);
            if (r[2] != 0) throw new SecurityException();
            return true;
        }, s -> {}, ms -> {});
        lost.run();
        assert lost.phase() == TypingSession.Phase.FAILED && reports.size() == 2;
        assert Arrays.equals(reports.get(1), UsKeyboard.release());
    }

    private static void pauseAndResume() throws Exception {
        for (boolean resume : new boolean[]{false, true}) {
            CountDownLatch paused = new CountDownLatch(1);
            TypingSession t = new TypingSession("abc", 6, r -> true, s -> {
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
