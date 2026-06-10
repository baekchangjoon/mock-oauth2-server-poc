package poc.app.web;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class MeController {

    /** B-2: 소셜 로그인 세션의 사용자 정보. 카카오는 OIDC claims, 네이버는 userinfo 응답 전체. */
    @GetMapping("/api/me")
    public Map<String, Object> me(@AuthenticationPrincipal OAuth2User user, Authentication authentication) {
        return Map.of(
                "registration", authentication.getName(),
                "attributes", user.getAttributes());
    }
}
