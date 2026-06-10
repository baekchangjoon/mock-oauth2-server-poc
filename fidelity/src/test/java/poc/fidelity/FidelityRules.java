package poc.fidelity;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Iterator;

/**
 * Provider별 응답 포맷 룰. Mock-vs-Golden 계약 테스트와 실계정 카나리가
 * 같은 룰을 공유해 "mock이 통과한 잣대를 실 provider도 통과하는가"를 측정한다.
 *
 * 포맷 함정(페르소나 가이드 2.3):
 * - 카카오 연령대는 물결(20~29), 네이버는 하이픈(20-29)
 * - 카카오 성별은 male/female, 네이버는 M/F/U
 * - 미동의 시 카카오는 필드 누락, 네이버는 null
 */
public final class FidelityRules {

    private FidelityRules() {
    }

    /** 카카오 L1 클레임 포맷 (mock 발급 JWT의 클레임 / 실 kakao_account 공통). */
    public static void validateKakaoClaimFormats(JsonNode node) {
        requireFormatIfPresent(node, "gender", "male|female", "카카오 gender는 male/female");
        requireFormatIfPresent(node, "age_range", "\\d{1,2}~\\d{1,3}", "카카오 age_range는 물결(~) 형식");
        requireFormatIfPresent(node, "birthyear", "\\d{4}", "카카오 birthyear는 YYYY");
        requireFormatIfPresent(node, "birthday", "\\d{4}", "카카오 birthday는 MMDD");
    }

    /** 네이버 /v1/nid/me 응답: envelope 구조 + response 필드 포맷. */
    public static void validateNaverUserInfo(JsonNode root) {
        require(root.hasNonNull("resultcode"), "네이버 응답에 resultcode 필요");
        require(root.hasNonNull("message"), "네이버 응답에 message 필요");
        require(root.hasNonNull("response"), "네이버 응답은 response 객체로 감싸야 함");
        JsonNode response = root.get("response");
        require(response.hasNonNull("id"), "네이버 response.id 필요");
        requireFormatIfPresent(response, "gender", "[MFU]", "네이버 gender는 M/F/U");
        requireFormatIfPresent(response, "age", "\\d{1,2}-\\d{1,3}", "네이버 age는 하이픈(-) 형식");
        requireFormatIfPresent(response, "birthday", "\\d{2}-\\d{2}", "네이버 birthday는 MM-DD");
        requireFormatIfPresent(response, "birthyear", "\\d{4}", "네이버 birthyear는 YYYY");
    }

    /** 본인인증(PortOne v2 verifiedCustomer 형태). */
    public static void validateIdentityVerification(JsonNode root) {
        require(root.hasNonNull("status"), "본인인증 응답에 status 필요");
        JsonNode customer = root.get("verifiedCustomer");
        require(customer != null && customer.isObject(), "verifiedCustomer 객체 필요");
        require(customer.hasNonNull("isForeigner") && customer.get("isForeigner").isBoolean(),
                "isForeigner는 boolean 필수");
        requireFormatIfPresent(customer, "birthDate", "\\d{4}-\\d{2}-\\d{2}", "birthDate는 yyyy-MM-dd");
        require(customer.hasNonNull("ci") && !customer.get("ci").asText().isBlank(), "ci 필수");
        require(customer.hasNonNull("di") && !customer.get("di").asText().isBlank(), "di 필수");
    }

    /** golden의 모든 키(중첩 포함)가 actual에도 존재하는지 — 누락은 drift 신호. */
    public static void requireGoldenKeys(JsonNode golden, JsonNode actual, String path) {
        for (Iterator<String> it = golden.fieldNames(); it.hasNext(); ) {
            String field = it.next();
            String fieldPath = path.isEmpty() ? field : path + "." + field;
            require(actual.has(field), "golden 필드 누락 (drift?): " + fieldPath);
            if (golden.get(field).isObject() && actual.get(field).isObject()) {
                requireGoldenKeys(golden.get(field), actual.get(field), fieldPath);
            }
        }
    }

    private static void requireFormatIfPresent(JsonNode node, String field, String regex, String message) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return; // 미동의/미검수 시 누락(카카오)·null(네이버)은 정상
        }
        require(value.asText().matches(regex), message + " (실제=" + value.asText() + ")");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
