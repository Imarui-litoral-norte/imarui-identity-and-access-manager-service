package br.com.imarui.ima.identity.api;

import br.com.imarui.ima.identity.api.controller.identity.AdminEmployeeIdentityController.EmployeePerson;
import jakarta.validation.Validation;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class EmployeePersonTest {
    @Test
    void optionalFieldsAreValidatedWhenPresent() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            var minimal = new EmployeePerson("Pessoa Teste", "52998224725", " ", null, "", "teste");
            assertThat(validator.validate(minimal)).isEmpty();
            assertThat(minimal.email()).isNull();
            assertThat(minimal.phoneNumber()).isNull();
            var invalid = new EmployeePerson("Pessoa Teste", "52998224725", "invalid",
                    LocalDate.now().plusDays(1), "123", "teste");
            assertThat(validator.validate(invalid)).hasSize(3);
        }
    }
}
