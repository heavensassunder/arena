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
        draftRetention();
        hidKeymap();
        draftSizePresets();
        complete();
        stopAndFailure();
        pauseAndResume();
        labPlanAndLog();
        labControlsAndSkip();
        labFatigueAndShiftTiming();
        System.out.println("Passed: draft retention/preflight, HID key mapping, ordinary typing, stop/failure/pause, and Lab Mode controls/plan/log/fatigue");
    }

    private static void drafts() {
        assert CodeDraft.LIMIT == 100000;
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

    private static void draftRetention() {
        assert !DraftRetention.preparedDraftWasReplaced(null, "editable");
        assert !DraftRetention.preparedDraftWasReplaced("same", "same");
        assert DraftRetention.preparedDraftWasReplaced("prepared", "replacement");
    }

    private static void hidKeymap() {
        HidKeyboardEncoder.Stroke lower = HidKeyboardEncoder.forCharacter('a', false);
        assert lower != null && lower.modifier == 0 && lower.usage == 0x04;
        HidKeyboardEncoder.Stroke upper = HidKeyboardEncoder.forCharacter('A', false);
        assert upper != null && upper.modifier == HidKeyboardEncoder.MOD_LEFT_SHIFT && upper.usage == 0x04;
        HidKeyboardEncoder.Stroke capsLower = HidKeyboardEncoder.forCharacter('a', true);
        assert capsLower != null && capsLower.modifier == HidKeyboardEncoder.MOD_LEFT_SHIFT;
        HidKeyboardEncoder.Stroke capsUpper = HidKeyboardEncoder.forCharacter('A', true);
        assert capsUpper != null && capsUpper.modifier == 0;
        HidKeyboardEncoder.Stroke brace = HidKeyboardEncoder.forCharacter('{', false);
        assert brace != null && brace.modifier == HidKeyboardEncoder.MOD_LEFT_SHIFT && brace.usage == 0x2f;
        HidKeyboardEncoder.Stroke newline = HidKeyboardEncoder.forCharacter('\n', false);
        assert newline != null && newline.usage == HidKeyboardEncoder.KEY_ENTER;
        for (char c = 0x20; c <= 0x7e; c++) {
            assert HidKeyboardEncoder.forCharacter(c, false) != null : "No direct-HID mapping for U+"
                    + Integer.toHexString(c);
        }
        assert HidKeyboardEncoder.forCharacter('\t', false) == null;
        assert HidKeyboardEncoder.forCharacter('é', false) == null;
        assert HidKeyboardEncoder.keyboardReport(2, 4).length == 8;
        assert HidKeyboardEncoder.emptyKeyboardReport().length == 8;
    }

    private static void draftSizePresets() {
        assert DraftSize.instruction(DraftSize.STANDARD).isEmpty();
        assert DraftSize.instruction(DraftSize.MINUTES_30).contains("4,500 source characters");
        assert DraftSize.instruction(DraftSize.HOUR_1).contains("9,000 source characters");
        assert DraftSize.instruction(DraftSize.HOURS_2).contains("15,000 source characters");
        assert DraftSize.instruction(DraftSize.HOURS_3).contains("22,500 source characters");
        assert DraftSize.instruction(DraftSize.HOURS_4).contains("30,000 source characters");
        assert DraftSize.instruction(DraftSize.HOURS_5).contains("37,500 source characters");
        for (int preset = DraftSize.MINUTES_30; preset <= DraftSize.HOURS_5; preset++) {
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
        assert first.baseCps >= 2.0 && first.baseCps <= HumanTyper.MAX_CPS;
        List<HumanTyper.Step> planA = first.plan(text);
        List<HumanTyper.Step> planB = second.plan(text);
        assert planA.size() == planB.size();
        boolean sawPause = false;
        boolean sawInjected = false;
        int deliberatePauseCount = 0;
        double fastestAllowedMs = 1000.0 / HumanTyper.MAX_CPS;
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
        assert log.contains("t_ms,type,char_code,injected,planned_delay_ms,actual_wait_ms,accepted,pause_skipped");
        assert log.contains("PAUSE,") && log.contains(",1,");
    }

    private static void labControlsAndSkip() {
        StringBuilder source = new StringBuilder();
        for (int i = 0; i < 500; i++) source.append("int value = 42; // test\n");
        String text = source.toString().trim();

        HumanTyper verbatim = HumanTyper.randomProfile(991L, false, HumanTyper.PAUSES_NONE);
        List<HumanTyper.Step> firstPlan = verbatim.plan(text);
        List<HumanTyper.Step> repeatedPlan = verbatim.plan(text);
        assert firstPlan.size() == repeatedPlan.size();
        for (int i = 0; i < firstPlan.size(); i++) {
            HumanTyper.Step a = firstPlan.get(i), b = repeatedPlan.get(i);
            assert a.type == b.type && a.ch == b.ch && a.delayMs == b.delayMs && a.injected == b.injected;
            assert a.type != HumanTyper.PAUSE;
            assert !a.injected;
        }
        assert verbatim.plannedTypoEvents() == 0;
        assert verbatim.plannedAutomaticPauses() == 0;
        assert verbatim.pauseChancePercent == 0 && verbatim.maxPauseSeconds == 0;

        HumanTyper zeroRates = HumanTyper.randomProfile(77L, true, 0, 0, 120);
        assert zeroRates.plannedTypoEvents() == 0;
        assert zeroRates.plannedAutomaticPauses() == 0;
        HumanTyper maxOneSecondRests = HumanTyper.randomProfile(77L, false, 0, 100, 1);
        assert maxOneSecondRests.plannedTypoEvents() == 0;
        int maxOneSecondPauseCount = 0;
        for (HumanTyper.Step step : maxOneSecondRests.plan(text)) {
            if (step.type == HumanTyper.PAUSE) {
                maxOneSecondPauseCount++;
                assert step.delayMs <= 1000;
            }
        }
        assert maxOneSecondPauseCount > 0;

        HumanTyper shortBreaks = HumanTyper.randomProfile(123456789L, false, HumanTyper.PAUSES_SHORT);
        List<HumanTyper.Step> shortPlan = shortBreaks.plan(text);
        int pauses = 0;
        for (HumanTyper.Step step : shortPlan) {
            if (step.type == HumanTyper.PAUSE && !step.injected) {
                pauses++;
                assert step.delayMs <= 15000;
            }
        }
        assert pauses > 0 && pauses == shortBreaks.plannedAutomaticPauses();

        TypingSession[] session = new TypingSession[1];
        boolean[] skipped = {false};
        session[0] = new TypingSession(text, HumanTyper.randomProfile(123456789L),
                step -> true, job -> {
                    if (!skipped[0] && job.isAutomaticPauseActive())
                        skipped[0] = job.skipAutomaticPause();
                }, millis -> {});
        session[0].run();
        assert skipped[0] && session[0].phase() == TypingSession.Phase.COMPLETE;
        assert session[0].labCsv().contains("actual_wait_ms,accepted,pause_skipped");
        assert session[0].labCsv().contains(",1\n");
    }

    private static void labFatigueAndShiftTiming() {
        assert HumanTyper.fatigueFactorAt(0) == 1.0;
        assert Math.abs(HumanTyper.fatigueFactorAt(1) - 1.08) < 0.000001;
        HumanTyper adjustedErrors = HumanTyper.randomProfile(123L, true, HumanTyper.PAUSES_NONE);
        assert Math.abs(adjustedErrors.errorRate - 0.03) < 0.000001;

        StringBuilder source = new StringBuilder();
        for (int i = 0; i < 1500; i++) source.append("aA");
        List<HumanTyper.Step> plan = HumanTyper.randomProfile(456L, false,
                HumanTyper.PAUSES_NONE).plan(source.toString());
        int checkedCaps = 0;
        long maxIntervalMs = (long) Math.ceil(1000.0 / HumanTyper.MAX_CPS);
        for (HumanTyper.Step step : plan) {
            assert step.delayMs >= maxIntervalMs;
            if (step.ch == 'A') {
                checkedCaps++;
                assert step.delayMs >= maxIntervalMs + 150;
            }
        }
        assert checkedCaps == 1500;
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
