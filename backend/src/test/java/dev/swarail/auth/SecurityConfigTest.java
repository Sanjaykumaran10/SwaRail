package dev.swarail.auth;

import java.util.Base64;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class SecurityConfigTest {
    private final SecurityConfig config=new SecurityConfig();
    private final String testKey=Base64.getEncoder().encodeToString(new byte[32]);
    @Test void rejectsMissingSecretOrWeakPasswordInDeployment() {
        assertThatThrownBy(()->config.jwtKey("",true,"long-test-password-for-unit-tests"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->config.jwtKey(testKey,true,"swarail_local"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->config.jwtKey("short",true,"long-test-password-for-unit-tests"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(config.jwtKey(testKey,true,"long-test-password-for-unit-tests").getEncoded()).hasSize(32);
    }
}
