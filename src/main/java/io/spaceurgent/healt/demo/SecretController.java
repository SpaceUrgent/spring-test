package io.spaceurgent.healt.demo;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SecretController {

    private final Config config;

    public SecretController(Config config) {
        this.config = config;
    }

    @GetMapping("/secret")
    public String getSecret() {
        return config.secret();
    }
}
