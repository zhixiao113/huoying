package dev.huoying.capture;

import dev.huoying.capture.VersusNameMatcher.Result;

/** Only a confirmed new VS screen can reopen a side that was already chosen. */
public final class VersusSelection {
    public enum Change { NONE, WAIT, LEFT, RIGHT }

    private boolean loading;
    private boolean decided;
    private boolean sideChosen;
    private long outsideSince = -1;
    private long previousAt = -1;
    private Result previous = Result.OUTSIDE;

    public void manual() {
        decided = true;
        sideChosen = true;
        outsideSince = -1;
    }

    public Change observe(Result result, long now) {
        Result last = now - previousAt <= 900 ? previous : Result.OUTSIDE;
        previous = result;
        previousAt = now;
        boolean battle = result == Result.BATTLE_LEFT || result == Result.BATTLE_RIGHT;
        if (battle || result == Result.OUTSIDE) {
            if (outsideSince < 0) outsideSince = now;
            if (now - outsideSince >= 3000) {
                loading = false;
                decided = false;
            }
            // Battle frames count as time away from VS, but must never reset an active timer.
            if (battle && !sideChosen && last == result) {
                sideChosen = true;
                return result == Result.BATTLE_LEFT ? Change.LEFT : Change.RIGHT;
            }
            return Change.NONE;
        }
        outsideSince = -1;
        if (last == Result.OUTSIDE || last == Result.BATTLE_LEFT || last == Result.BATTLE_RIGHT
                || decided) return Change.NONE;
        boolean entered = !loading;
        loading = true;
        if (result != Result.UNKNOWN && last == result) {
            decided = true;
            sideChosen = true;
            return result == Result.LEFT ? Change.LEFT : Change.RIGHT;
        }
        if (entered) sideChosen = false;
        return entered ? Change.WAIT : Change.NONE;
    }
}
