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
        labPaceAndVerticalCorrection();
        labCodeAwarePauses();
        System.out.println("Passed: draft retention/preflight, HID key mapping, ordinary typing, stop/failure/pause, and Lab Mode controls/plan/log/pacing/syntax pauses/cursor corrections");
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
        assert first.baseCps >= HumanTyper.MIN_BASE_CPS && first.baseCps <= HumanTyper.MAX_CPS;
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
        assert log.contains(",plan_version=" + HumanTyper.PLAN_VERSION + ",result=COMPLETE");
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
            if (step.type == HumanTyper.PAUSE && !step.injected) {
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

    private static void labPaceAndVerticalCorrection() {
        double slowestBaseline = HumanTyper.MAX_CPS;
        double fastestBaseline = 0;
        for (long seed = 0; seed < 256; seed++) {
            HumanTyper profile = HumanTyper.randomProfile(seed * 65537L, false,
                    HumanTyper.PAUSES_NONE);
            slowestBaseline = Math.min(slowestBaseline, profile.baseCps);
            fastestBaseline = Math.max(fastestBaseline, profile.baseCps);
        }
        assert slowestBaseline < 0.7 && fastestBaseline > 3.2;

        StringBuilder sample = new StringBuilder();
        for (int i = 0; i < 1200; i++) sample.append('a');
        List<HumanTyper.Step> pacePlan = HumanTyper.randomProfile(7788L, false,
                HumanTyper.PAUSES_NONE).plan(sample.toString());
        long fastestDelay = Long.MAX_VALUE;
        long slowestDelay = 0;
        long minWindowAverage = Long.MAX_VALUE;
        long maxWindowAverage = 0;
        long windowTotal = 0;
        int windowChars = 0;
        long minIntervalMs = (long) Math.ceil(1000.0 / HumanTyper.MAX_CPS);
        for (HumanTyper.Step step : pacePlan) {
            if (step.type != HumanTyper.CHAR) continue;
            fastestDelay = Math.min(fastestDelay, step.delayMs);
            slowestDelay = Math.max(slowestDelay, step.delayMs);
            assert step.delayMs >= minIntervalMs;
            windowTotal += step.delayMs;
            if (++windowChars == 4) {
                long average = windowTotal / windowChars;
                minWindowAverage = Math.min(minWindowAverage, average);
                maxWindowAverage = Math.max(maxWindowAverage, average);
                windowTotal = 0;
                windowChars = 0;
            }
        }
        assert slowestDelay > fastestDelay;
        assert maxWindowAverage - minWindowAverage > 300;

        String text = "a\nb\nc";
        boolean exercisedVerticalCorrection = false;
        for (long seed = 0; seed < 256; seed++) {
            HumanTyper profile = new HumanTyper(seed, 2.0, 1.0);
            List<HumanTyper.Step> plan = profile.plan(text);
            boolean movedUp = false;
            boolean movedDown = false;
            for (HumanTyper.Step step : plan) {
                if (step.type == HumanTyper.CURSOR_UP) movedUp = true;
                if (step.type == HumanTyper.CURSOR_DOWN) movedDown = true;
            }
            if (!movedUp || !movedDown) continue;
            assert profile.plannedTypoEvents() == 1;
            assert profile.plannedCorrectedTypos() == 1;
            assert profile.plannedUncorrectedTypos() == 0;
            assert replayLabSteps(plan).equals(text);
            TypingSession session = new TypingSession(text, new HumanTyper(seed, 2.0, 1.0),
                    step -> true, job -> {}, millis -> {});
            session.run();
            assert session.phase() == TypingSession.Phase.COMPLETE;
            assert session.labCsv().contains(",UP,0,1,");
            assert session.labCsv().contains(",DOWN,0,1,");
            exercisedVerticalCorrection = true;
            break;
        }
        assert exercisedVerticalCorrection;
    }

    private static void labCodeAwarePauses() {
        String text = "if (ready) {\n    total = value + 1;\n}\nreturn total;";
        boolean sawCodePause = false;
        for (long seed = 0; seed < 256; seed++) {
            HumanTyper profile = HumanTyper.randomProfile(seed * 65537L,
                    false, 0, 0, 0);
            List<HumanTyper.Step> plan = profile.plan(text);
            int sourcePosition = 0;
            boolean sawThisSeed = false;
            for (HumanTyper.Step step : plan) {
                if (step.type == HumanTyper.CHAR) {
                    sourcePosition++;
                } else if (step.type == HumanTyper.PAUSE) {
                    assert step.injected && step.delayMs >= 120 && step.delayMs <= 2500;
                    assert sourcePosition > 0 && sourcePosition < text.length();
                    char previous = text.charAt(sourcePosition - 1);
                    char next = text.charAt(sourcePosition);
                    boolean codeBoundary = previous == '}' || previous == '{' || previous == ';'
                            || previous == ':' || previous == ',' || previous == ')'
                            || previous == ']' || (isCodeOperator(previous) && next == ' ')
                            || (previous == '\n' && (next == ' ' || structuralLineBoundary(text, sourcePosition)));
                    assert codeBoundary;
                    sawThisSeed = true;
                } else {
                    throw new AssertionError("Unexpected action without simulated typos: " + step.type);
                }
            }
            assert profile.plannedAutomaticPauses() == 0;
            if (sawThisSeed) {
                sawCodePause = true;
                break;
            }
        }
        assert sawCodePause;
    }

    private static boolean isCodeOperator(char character) {
        return "=+-*/%<>!&|^?".indexOf(character) >= 0;
    }

    private static boolean structuralLineBoundary(String text, int nextIndex) {
        int lineStart = text.lastIndexOf('\n', nextIndex - 2) + 1;
        String completedLine = text.substring(lineStart, nextIndex - 1).trim();
        return completedLine.endsWith(":") || completedLine.endsWith("{")
                || completedLine.endsWith("}") || completedLine.startsWith("def ")
                || completedLine.startsWith("class ") || completedLine.startsWith("function ");
    }

    private static String replayLabSteps(List<HumanTyper.Step> plan) {
        StringBuilder field = new StringBuilder();
        int cursor = 0;
        for (HumanTyper.Step step : plan) {
            if (step.type == HumanTyper.CHAR) {
                field.insert(cursor++, step.ch);
            } else if (step.type == HumanTyper.BACKSPACE) {
                if (cursor > 0) field.deleteCharAt(--cursor);
            } else if (step.type == HumanTyper.CURSOR_HOME) {
                while (cursor > 0 && field.charAt(cursor - 1) != '\n') cursor--;
            } else if (step.type == HumanTyper.CURSOR_END) {
                int lineEnd = field.indexOf("\n", cursor);
                cursor = lineEnd < 0 ? field.length() : lineEnd;
            } else if (step.type == HumanTyper.CURSOR_RIGHT) {
                if (cursor < field.length()) cursor++;
            } else if (step.type == HumanTyper.CURSOR_UP) {
                int lineStart = field.lastIndexOf("\n", cursor - 1) + 1;
                if (lineStart > 0) {
                    int previousStart = field.lastIndexOf("\n", lineStart - 2) + 1;
                    cursor = previousStart;
                }
            } else if (step.type == HumanTyper.CURSOR_DOWN) {
                int lineEnd = field.indexOf("\n", cursor);
                if (lineEnd >= 0) cursor = lineEnd + 1;
            } else if (step.type != HumanTyper.PAUSE) {
                throw new AssertionError("Unexpected Lab Mode action: " + step.type);
            }
        }
        return field.toString();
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
