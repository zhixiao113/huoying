package dev.huoying.backend;

import dev.huoying.game.HuoyingGame;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.net.URI;
import java.util.List;

@EnableScheduling
@SpringBootApplication
public class BackendApplication {
    public static void main(String[] args) {
        SpringApplication.run(BackendApplication.class, args);
    }

    @Bean
    GameProfile huoying() {
        return new GameProfile(HuoyingGame.GAME_ID, HuoyingGame.GAME_NAME,
                URI.create("https://hyrz.qq.com/"),
                URI.create("https://hyrz.qq.com/web202003/newsList.html"),
                List.of(HuoyingGame.substitution()));
    }
}
