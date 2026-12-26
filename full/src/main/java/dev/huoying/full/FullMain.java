package dev.huoying.full;

import dev.huoying.automation.ContentRect;
import dev.huoying.automation.DryRun;
import dev.huoying.automation.Gesture;
import dev.huoying.automation.GestureRecorder;
import dev.huoying.automation.OcrClick;
import dev.huoying.cli.TimerConsole;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

public final class FullMain {
    private static final URI NEWS = URI.create("http://127.0.0.1:18766/api/v1/games/huoying/news");

    private FullMain() {}

    public static void main(String[] args) {
        if (args.length == 1) {
            switch (args[0]) {
                case "--automation-demo" -> { preview(); return; }
                case "--news" -> {
                    if (!news()) System.exit(1);
                    return;
                }
                case "--help" -> System.out.println("Full options: --automation-demo | --news");
            }
        }
        TimerConsole.main(args);
    }

    private static void preview() {
        var recorder = new GestureRecorder(new ContentRect(0, 0, 1920, 1080));
        recorder.record(1000, 0, Gesture.Action.DOWN, 200, 400);
        recorder.record(1080, 0, Gesture.Action.MOVE, 300, 440);
        recorder.record(1160, 0, Gesture.Action.UP, 400, 480);
        var target = new ContentRect(0, 48, 1280, 720);
        System.out.println("Gesture preview (no device input)");
        DryRun.play(recorder.finish(), target, () -> false, System.out::println);

        System.out.println("OCR preview (synthetic match)");
        var match = new OcrClick.Match("OK", 0.97, new ContentRect(200, 180, 80, 40));
        OcrClick.plan("OK", 0.90, target, List.of(match))
                .ifPresent(tap -> DryRun.play(tap, target, () -> false, System.out::println));
    }

    private static boolean news() {
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        var request = HttpRequest.newBuilder(NEWS).timeout(Duration.ofSeconds(5))
                .header("Accept", "application/json").build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() == 200) {
                System.out.println(response.body());
                return true;
            }
            System.err.println("News request failed: HTTP " + response.statusCode() + " at " + NEWS);
        } catch (HttpTimeoutException error) {
            System.err.println("News request timed out at " + NEWS);
        } catch (IOException error) {
            System.err.println("Cannot load news. Check that the backend is running at " + NEWS);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            System.err.println("News request interrupted.");
        }
        return false;
    }
}
