package poc.app.identity;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.Map;

/** L3 레이어: 본인인증 provider(PortOne v2 형태)에서 sub의 내/외국인 여부를 조회한다. */
@Component
public class IdentityClient {

    public record IdentityStatus(boolean verified, boolean foreigner) {
    }

    private final RestClient restClient;

    public IdentityClient(@Value("${identity.verification.base-url}") String baseUrl) {
        this.restClient = RestClient.builder().baseUrl(baseUrl).build();
    }

    public IdentityStatus lookup(String sub) {
        try {
            Map<String, Object> body = restClient.get()
                    .uri("/identity-verifications/{sub}", sub)
                    .retrieve()
                    .body(new ParameterizedTypeReference<Map<String, Object>>() {
                    });
            @SuppressWarnings("unchecked")
            Map<String, Object> customer =
                    (Map<String, Object>) body.getOrDefault("verifiedCustomer", Map.of());
            return new IdentityStatus(
                    "VERIFIED".equals(body.get("status")),
                    Boolean.TRUE.equals(customer.get("isForeigner")));
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 404) {
                return new IdentityStatus(false, false);
            }
            throw e;
        }
    }
}
