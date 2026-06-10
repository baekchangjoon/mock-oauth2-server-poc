package poc.app.policy;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.Optional;

/** L2 레이어: sub → 앱 도메인 속성(회원등급, 거주구분) 인메모리 시드. */
@Component
public class UserSeedRepository {

    public record SeedUser(String userGrade, String residency) {
    }

    private final Map<String, SeedUser> users;

    public UserSeedRepository(ObjectMapper objectMapper) {
        try (InputStream in = new ClassPathResource("data/users-seed.json").getInputStream()) {
            this.users = objectMapper.readValue(in, new TypeReference<Map<String, SeedUser>>() {
            });
        } catch (IOException e) {
            throw new UncheckedIOException("users-seed.json 로드 실패", e);
        }
    }

    public Optional<SeedUser> find(String sub) {
        return Optional.ofNullable(users.get(sub));
    }
}
