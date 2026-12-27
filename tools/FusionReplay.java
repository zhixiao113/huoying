// Offline comparison only. No HTTP requests, wall-clock sleeps or game interaction.
import dev.huoying.game.HuoyingGame;
import dev.huoying.recognition.ChakraObservation;
import dev.huoying.recognition.FrameObservation;
import dev.huoying.recognition.OfflineRecognitionProfile;
import dev.huoying.recognition.RecognitionCoordinator;
import dev.huoying.timer.CooldownTimer;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.concurrent.atomic.AtomicLong;

class FusionReplay {
    public static void main(String[] args) throws Exception {
        var clock = new AtomicLong();
        var profile = OfflineRecognitionProfile.initial();
        var rule = HuoyingGame.substitution();
        var visual = new RecognitionCoordinator(new CooldownTimer(rule, clock::get), profile);
        var fused = RecognitionCoordinator.fused(new CooldownTimer(rule, clock::get), profile);
        var input = new BufferedReader(new InputStreamReader(System.in));
        for (String line; (line = input.readLine()) != null; ) {
            var fields = line.split(",", -1);
            long t = Long.parseLong(fields[0]);
            clock.set(t);
            // Binary rule outcomes for an isolated experiment, not calibrated probabilities.
            var frame = new FrameObservation(1, t, "", 0, fields[1].equals("1") ? 1 : 0);
            var chakra = fields[2].isEmpty() ? null : new ChakraObservation(1, t, Double.parseDouble(fields[2]), 1);
            emit("visual", t, visual.accept(frame));
            emit("fused", t, fused.accept(frame, chakra));
        }
    }

    private static void emit(String mode, long t, RecognitionCoordinator.Outcome outcome) {
        switch (outcome.substitutionDecision()) {
            case STARTED, ALREADY_ACTIVE -> System.out.println(mode + "," + t + "," + outcome.substitutionDecision());
            default -> { }
        }
    }
}
