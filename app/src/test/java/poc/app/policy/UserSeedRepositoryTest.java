package poc.app.policy;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class UserSeedRepositoryTest {

    @Test
    void 시드에_있는_sub는_도메인_속성을_반환() throws Exception {
        var repository = new UserSeedRepository(new ObjectMapper());
        assertThat(repository.find("persona-military-man"))
                .hasValueSatisfying(u -> assertThat(u.userGrade()).isEqualTo("MILITARY"));
        assertThat(repository.find("persona-overseas-korean"))
                .hasValueSatisfying(u -> assertThat(u.residency()).isEqualTo("OVERSEAS_KOREAN"));
    }

    @Test
    void 시드에_없는_sub는_empty() throws Exception {
        var repository = new UserSeedRepository(new ObjectMapper());
        assertThat(repository.find("unknown-sub")).isEmpty();
    }
}
