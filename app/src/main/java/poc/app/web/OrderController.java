package poc.app.web;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
public class OrderController {

    /** B-1: Bearer JWT로 보호되는 비즈니스 API. */
    @GetMapping("/api/orders")
    public List<Map<String, Object>> orders(@AuthenticationPrincipal Jwt jwt) {
        return List.of(
                Map.of("orderId", "order-1", "owner", jwt.getSubject()),
                Map.of("orderId", "order-2", "owner", jwt.getSubject()));
    }
}
