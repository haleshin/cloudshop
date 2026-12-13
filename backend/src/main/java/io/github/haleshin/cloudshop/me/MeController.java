package io.github.haleshin.cloudshop.me;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import io.github.haleshin.cloudshop.security.CurrentUser;

/** Who the API thinks you are: proves a token from the SPA was accepted. Needs the scope. */
@RestController
public class MeController {

    @GetMapping("/api/me")
    public Map<String, String> me(@AuthenticationPrincipal Jwt jwt) {
        CurrentUser user = CurrentUser.from(jwt);
        Map<String, String> body = new LinkedHashMap<>();
        body.put("userId", user.id());
        body.put("name", user.name());
        return body;
    }
}
