package poc.app.web;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import poc.app.identity.IdentityClient;

import java.util.Map;

@RestController
public class IdentityController {

    private final IdentityClient identityClient;

    public IdentityController(IdentityClient identityClient) {
        this.identityClient = identityClient;
    }

    @GetMapping("/api/identity/status")
    public Map<String, Object> status(@AuthenticationPrincipal Jwt jwt) {
        var identity = identityClient.lookup(jwt.getSubject());
        return Map.of(
                "sub", jwt.getSubject(),
                "verified", identity.verified(),
                "foreigner", identity.foreigner());
    }
}
