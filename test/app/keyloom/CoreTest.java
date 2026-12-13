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
        draftSizePresets();
        complete();
        stopAndFailure();
        pauseAndResume();
        labPlanAndLog();
        System.out.println("Passed: draft preflight, ordinary typing, stop/failure/pause, and Lab Mode plan/log");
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

    private static void draftSizePresets() {
        assert DraftSize.instruction(DraftSize.STANDARD).isEmpty();
        assert DraftSize.instruction(DraftSize.MINUTES_30).contains("4,500 source characters");
        assert DraftSize.instruction(DraftSize.HOUR_1).contains("9,000 source characters");
        assert DraftSize.instruction(DraftSize.HOURS_2).contains("15,000 source characters");
        for (int preset = DraftSize.MINUTES_30; preset <= DraftSize.HOURS_2; preset++) {
            assert DraftSize.instruction(preset).contains("not a promise about typing time");
            assert DraftSize.instruction(preset).contains(String.valueOf(CodeDraft.LIMIT));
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

    private static void labPlanAndLog() {
        StringBuilder source = new StringBuilder();
        for (int i = 0; i < 500; i++) source.append("int value = 42; // test\n");
        String text = source.toString().trim();
        HumanTyper first = HumanTyper.randomProfile(123456789L);
        HumanTyper second = HumanTyper.randomProfile(123456789L);
        assert first.baseCps >= 2.0 && first.baseCps < 4.5;
        List<HumanTyper.Step> planA = first.plan(text);
        List<HumanTyper.Step> planB = second.plan(text);
        assert planA.size() == planB.size();
        boolean sawPause = false;
        boolean sawInjected = false;
        int deliberatePauseCount = 0;
        double fastestAllowedMs = 1000.0 / (first.baseCps * 1.10);
        for (int i = 0; i < planA.size(); i++) {
            HumanTyper.Step a = planA.get(i), b = planB.get(i);
            assert a.type == b.type && a.ch == b.ch && a.delayMs == b.delayMs && a.injected == b.injected;
            assert a.delayMs >= 0;
            if (a.type == HumanTyper.CHAR) assert a.delayMs + 1 >= fastestAllowedMs;
            if (a.type == HumanTyper.PAUSE) {
                sawPause = true;
                if (!a.injected) {
                    deliberatePauseCount++;
                    assert a.delayMs <= 120000;
                }
            }
            if (a.injected) sawInjected = true;
        }
        assert sawPause && sawInjected;
        assert deliberatePauseCount > 0 && deliberatePauseCount < text.length() / 150;
        long estimated = HumanTyper.randomProfile(123456789L).estimateMs(text);
        final int[] sent = {0};
        TypingSession session = new TypingSession(text, HumanTyper.randomProfile(123456789L),
                step -> { sent[0]++; return true; }, job -> {}, millis -> {});
        session.run();
        assert session.isLab() && session.phase() == TypingSession.Phase.COMPLETE;
        assert estimated == session.plannedDurationMs();
        assert sent[0] == session.sent() && session.sent() > text.length();
        String log = session.labCsv();
        assert log.contains("# synthetic_keyloom_demo,seed=123456789");
        assert log.contains("# reviewed_text_base64=");
        assert log.contains("t_ms,type,char_code,injected,planned_delay_ms,accepted");
        assert log.contains("PAUSE,") && log.contains(",1,");
    }

    private static void pauseAndResume() throws Exception {
        for (boolean resume : new boolean[]{false, true}) {
            CountDownLatch paused = new CountDownLatch(1);
            boolean[] pausedOnce = {false};
            TypingSession t = new TypingSession("abc", 6, c -> true, s -> {
                if (!pausedOnce[0] && s.sent() == 1 && s.phase() == TypingSession.Phase.TYPING) {
                    pausedOnce[0] = true;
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
