package dev.huoying.cli;

import dev.huoying.game.HuoyingGame;
import dev.huoying.timer.CooldownTimer;
import dev.huoying.timer.CooldownTimer.Side;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.util.Locale;

/** Local adapter for supplying observations before a capture provider is available. */
public final class TimerConsole {
    private static final String USAGE = "[--duration-ms N] [--demo | --countdown | --help]";
    private static final String COMMANDS =
            "name NAME | opponent SCORE | self SCORE | status | set MS | clear | watch | round | quit";

    private TimerConsole() {}

    public static void main(String[] args) {
        try {
            var reader = System.console() == null ? new InputStreamReader(System.in) : System.console().reader();
            run(args, new BufferedReader(reader), System.out);
        } catch (IllegalArgumentException error) {
            System.err.println("Invalid arguments. Usage: " + USAGE);
            System.exit(2);
        } catch (IOException error) {
            System.err.println("Cannot read input: " + error.getMessage());
            System.exit(1);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        }
    }

    static void run(String[] args, BufferedReader input, PrintStream output)
            throws IOException, InterruptedException {
        int index = 0;
        long duration = HuoyingGame.DEFAULT_COOLDOWN_MS;
        if (args.length >= 2 && args[0].equals("--duration-ms")) {
            duration = Long.parseLong(args[1]);
            index = 2;
        }
        if (args.length > index + 1) throw new IllegalArgumentException();
        var timer = new CooldownTimer(HuoyingGame.substitution(duration));
        if (args.length == index) {
            interactive(timer, input, output);
            return;
        }
        switch (args[index]) {
            case "--help" -> output.println(USAGE + "\n" + COMMANDS);
            case "--demo" -> {
                timer.setOpponent("Demo");
                observe(timer, Side.SELF, 1, output);
                observe(timer, Side.OPPONENT, 1, output);
                status(timer.snapshot(), output);
            }
            case "--countdown" -> {
                timer.correct(duration);
                watch(timer, output);
            }
            default -> throw new IllegalArgumentException();
        }
    }

    private static void interactive(CooldownTimer timer, BufferedReader input, PrintStream output)
            throws IOException, InterruptedException {
        output.println(COMMANDS);
        for (String line; (line = input.readLine()) != null;) {
            if (line.isBlank()) continue;
            String[] parts = line.strip().split("\\s+", 2);
            String command = parts[0].toLowerCase(Locale.ROOT);
            boolean takesValue = switch (command) {
                case "name", "opponent", "self", "set" -> true;
                default -> false;
            };
            try {
                if (takesValue != (parts.length == 2)) throw new IllegalArgumentException();
                switch (command) {
                    case "name" -> timer.setOpponent(parts[1]);
                    case "opponent", "self" -> observe(timer, Side.valueOf(command.toUpperCase(Locale.ROOT)),
                            Double.parseDouble(parts[1]), output);
                    case "set" -> timer.correct(Long.parseLong(parts[1]));
                    case "clear" -> timer.correct(0);
                    case "round" -> timer.nextRound();
                    case "watch" -> { watch(timer, output); continue; }
                    case "status" -> { }
                    case "quit" -> { return; }
                    default -> throw new IllegalArgumentException();
                }
                status(timer.snapshot(), output);
            } catch (IllegalArgumentException error) {
                output.println("Invalid command or value. " + COMMANDS);
            }
        }
    }

    private static void observe(CooldownTimer timer, Side side, double confidence, PrintStream output) {
        var event = new CooldownTimer.Event(timer.snapshot().round(), timer.nowMs(), side, confidence);
        output.println(timer.observe(event));
    }

    private static void watch(CooldownTimer timer, PrintStream output) throws InterruptedException {
        while (true) {
            var snapshot = timer.snapshot();
            status(snapshot, output);
            if (!snapshot.active()) return;
            Thread.sleep(Math.min(1000, snapshot.remainingMs()));
        }
    }

    private static void status(CooldownTimer.Snapshot snapshot, PrintStream output) {
        output.printf("round=%d opponent=%s remainingMs=%d active=%b%n",
                snapshot.round(), snapshot.opponent().isEmpty() ? "?" : snapshot.opponent(),
                snapshot.remainingMs(), snapshot.active());
    }
}
