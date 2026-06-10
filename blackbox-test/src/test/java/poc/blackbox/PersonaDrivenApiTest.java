package poc.blackbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.restassured.response.Response;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static poc.blackbox.TestEnv.APP_BASE;
import static poc.blackbox.TestEnv.issueToken;

/**
 * 페르소나 SSOT(personas/catalog.json) 기반 데이터 주도 테스트.
 * 실제로는 구하기 힘든 사용자(14세 미만, 외국인, 군인 등)를 클레임 선언만으로 재현한다.
 */
class PersonaDrivenApiTest {

    static final Path CATALOG = Path.of("..", "personas", "catalog.json");

    record PersonaCase(String id, String name, JsonNode expectedPolicy) {
        @Override
        public String toString() {
            return id + " (" + name + ")";
        }
    }

    static Stream<PersonaCase> personaCatalog() throws Exception {
        JsonNode root = new ObjectMapper().readTree(CATALOG.toFile());
        List<PersonaCase> cases = new ArrayList<>();
        root.get("personas").forEach(p -> cases.add(new PersonaCase(
                p.get("id").asText(),
                p.get("name").asText(),
                p.get("expectedPolicy"))));
        return cases.stream();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("personaCatalog")
    void personaPolicyMatchesCatalog(PersonaCase persona) {
        String token = issueToken("kakao", "persona:" + persona.id());

        Response response = given()
                .header("Authorization", "Bearer " + token)
                .when()
                .get(APP_BASE + "/api/profile-policy");

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode expected = persona.expectedPolicy();
        expected.fieldNames().forEachRemaining(field -> {
            String actual = response.jsonPath().getString(field);
            assertThat(actual)
                    .as("페르소나 %s의 %s", persona.id(), field)
                    .isEqualTo(expected.get(field).asText());
        });
    }
}
