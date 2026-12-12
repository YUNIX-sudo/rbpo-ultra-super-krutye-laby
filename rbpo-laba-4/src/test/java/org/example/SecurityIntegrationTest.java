package org.example;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.model.User;
import org.example.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:security;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.sql.init.mode=never", "spring.jpa.show-sql=false"
})
@AutoConfigureMockMvc
class SecurityIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired ObjectMapper json;
    Long volunteerId;
    final String password = "SecurePassword123!";

    @BeforeEach void seed() {
        users.deleteAll();
        volunteerId = account("volunteer@example.com", "VOLUNTEER", 1).getId();
        account("coordinator@example.com", "COORDINATOR", 1);
        account("disabled@example.com", "VOLUNTEER", 0);
    }
    User account(String email, String role, int active) {
        User u = new User(); u.setName("Test"); u.setEmail(email); u.setRole(role);
        u.setPassword(encoder.encode(password)); u.setIsActive(active);
        return users.save(u);
    }
    String registration(String email, String pass) throws Exception {
        return json.writeValueAsString(Map.of("name", "New user", "email", email, "password", pass));
    }
    @Test void basicAuthentication() throws Exception {
        mvc.perform(get("/api/users")).andExpect(status().isUnauthorized()).andExpect(header().exists("WWW-Authenticate"));
        mvc.perform(get("/api/users").with(httpBasic("coordinator@example.com", "wrong"))).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/users").with(httpBasic("disabled@example.com", password))).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/users").with(httpBasic("coordinator@example.com", password)))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].password").doesNotExist());
    }
    @Test void rolesAndOwnership() throws Exception {
        mvc.perform(get("/api/users").with(httpBasic("volunteer@example.com", password))).andExpect(status().isForbidden());
        mvc.perform(get("/api/users/" + volunteerId).with(httpBasic("volunteer@example.com", password))).andExpect(status().isOk());
        Long other = users.findByEmail("coordinator@example.com").orElseThrow().getId();
        mvc.perform(get("/api/users/" + other).with(httpBasic("volunteer@example.com", password))).andExpect(status().isForbidden());
        mvc.perform(patch("/api/users/" + volunteerId).with(httpBasic("volunteer@example.com", password)).with(csrf())
                .contentType("application/json").content("{\"role\":\"COORDINATOR\"}"))
                .andExpect(status().isForbidden());
        assertThat(users.findById(volunteerId).orElseThrow().getRole()).isEqualTo("VOLUNTEER");
    }
    @Test void csrfRequiredEvenForRegistration() throws Exception {
        mvc.perform(get("/api/auth/csrf")).andExpect(status().isOk()).andExpect(jsonPath("$.token").isNotEmpty());
        mvc.perform(post("/api/auth/register").contentType("application/json").content(registration("new@example.com", password)))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/register").with(csrf().useInvalidToken()).contentType("application/json")
                .content(registration("new@example.com", password))).andExpect(status().isForbidden());
        mvc.perform(delete("/api/users/" + volunteerId).with(httpBasic("coordinator@example.com", password)))
                .andExpect(status().isForbidden());
    }
    @org.springframework.test.annotation.DirtiesContext(methodMode = org.springframework.test.annotation.DirtiesContext.MethodMode.BEFORE_METHOD)
    @Test void realCookieAndHeaderCsrfFlow() throws Exception {
        var result = mvc.perform(get("/api/auth/csrf")).andExpect(status().isOk()).andReturn();
        String token = json.readTree(result.getResponse().getContentAsString()).get("token").asText();
        var cookie = result.getResponse().getCookie("XSRF-TOKEN");
        assertThat(cookie).isNotNull();
        mvc.perform(post("/api/auth/register").cookie(cookie).header("X-XSRF-TOKEN", token)
                .contentType("application/json").content(registration("cookie@example.com", password)))
                .andExpect(status().isCreated());
    }
    @Test void registrationValidationHashingAndUniqueness() throws Exception {
        mvc.perform(post("/api/auth/register").with(csrf()).contentType("application/json").content(registration("new@example.com", "123")))
                .andExpect(status().isBadRequest()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("\"123\""))));
        mvc.perform(post("/api/auth/register").with(csrf()).contentType("application/json").content(registration("new@example.com", password)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.password").doesNotExist()).andExpect(jsonPath("$.role").value("VOLUNTEER"));
        User u = users.findByEmail("new@example.com").orElseThrow();
        assertThat(u.getPassword()).isNotEqualTo(password);
        assertThat(encoder.matches(password, u.getPassword())).isTrue();
        assertThat(json.writeValueAsString(u)).doesNotContain("password", u.getPassword());
        mvc.perform(post("/api/auth/register").with(csrf()).contentType("application/json").content(registration("new@example.com", password)))
                .andExpect(status().isBadRequest());
    }
    @Test void passwordChangeIsPersisted() throws Exception {
        String next = "ChangedPassword456!";
        mvc.perform(patch("/api/users/" + volunteerId).with(httpBasic("volunteer@example.com", password)).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(Map.of("password", next))))
                .andExpect(status().isOk());
        mvc.perform(get("/api/users/" + volunteerId).with(httpBasic("volunteer@example.com", next))).andExpect(status().isOk());
        mvc.perform(get("/api/users/" + volunteerId).with(httpBasic("volunteer@example.com", password))).andExpect(status().isUnauthorized());
    }
}
