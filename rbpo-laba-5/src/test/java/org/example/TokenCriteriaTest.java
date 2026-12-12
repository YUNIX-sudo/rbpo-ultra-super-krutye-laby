package org.example;
import com.fasterxml.jackson.databind.*;
import org.example.model.*;
import org.example.repository.*;
import org.example.securityandauth.JwtService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import java.time.Instant;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
@SpringBootTest(properties={"server.port=0", "spring.datasource.url=jdbc:h2:mem:review;MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=", "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect", "spring.jpa.hibernate.ddl-auto=create-drop", "spring.sql.init.mode=never", "spring.jpa.show-sql=false", "jwt.secret=review-only-test-key-at-least-32-bytes-long-12345678", "jwt.access-token-expiration-seconds=900", "jwt.refresh-token-expiration-seconds=604800"})
@AutoConfigureMockMvc
class TokenCriteriaTest {
 @Autowired MockMvc mvc; @Autowired ObjectMapper json; @Autowired UserRepository users;
 @Autowired UserSessionRepository sessions; @Autowired PasswordEncoder encoder; @Autowired JwtService jwt;
 @BeforeEach void seed(){ sessions.deleteAll(); users.deleteAll(); User u=new User(); u.setName("Review");u.setEmail("review@example.com");u.setPassword(encoder.encode("SecurePassword123!"));u.setRole("COORDINATOR");u.setIsActive(1);users.save(u); }
 JsonNode login() throws Exception {return json.readTree(mvc.perform(post("/auth/login").contentType("application/json").content("{\"email\":\"review@example.com\",\"password\":\"SecurePassword123!\",\"deviceId\":\"review-device\"}")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());}
 JsonNode refresh(String token) throws Exception {return json.readTree(mvc.perform(post("/auth/refresh").contentType("application/json").content(json.createObjectNode().put("refreshToken",token).toString())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());}
 @Test void tokenAuthenticationAndValidation() throws Exception {
  var pair=login();String a=pair.get("accessToken").asText(), r=pair.get("refreshToken").asText();
  mvc.perform(get("/api/users")).andExpect(status().isUnauthorized());
  mvc.perform(get("/api/users").header("Authorization","Bearer "+a)).andExpect(status().isOk());
  mvc.perform(get("/api/users").header("Authorization","Bearer "+r)).andExpect(status().isUnauthorized());
  mvc.perform(get("/api/users").header("Authorization","Bearer "+a.substring(0,a.length()/2)+"broken")).andExpect(status().isUnauthorized());
  String expired=jwt.generateAccessToken("review@example.com","COORDINATOR",Instant.now().minusSeconds(60),Instant.now().minusSeconds(10));
  mvc.perform(get("/api/users").header("Authorization","Bearer "+expired)).andExpect(status().isUnauthorized());
 }
 @Test void rotationAndRepositoryState() throws Exception {
  var first=login();var row=sessions.findByRefreshToken(first.get("refreshToken").asText()).orElseThrow(); assertThat(row.getDeviceId()).isEqualTo("review-device");assertThat(row.getStatus()).isEqualTo(SessionStatus.ACTIVE);
  var second=refresh(first.get("refreshToken").asText()); assertThat(second.get("refreshToken").asText()).isNotEqualTo(first.get("refreshToken").asText());
  assertThat(sessions.findById(row.getId()).orElseThrow().getStatus()).isEqualTo(SessionStatus.USED);
  mvc.perform(post("/auth/refresh").contentType("application/json").content(json.createObjectNode().put("refreshToken",first.get("refreshToken").asText()).toString())).andExpect(status().isUnauthorized());
  assertThat(sessions.findById(row.getId()).orElseThrow().getStatus()).isEqualTo(SessionStatus.REVOKED);
  // Replay revokes the entire session family, including the successor pair.
  mvc.perform(get("/api/users").header("Authorization","Bearer "+first.get("accessToken").asText())).andExpect(status().isUnauthorized());
  mvc.perform(get("/api/users").header("Authorization","Bearer "+second.get("accessToken").asText())).andExpect(status().isUnauthorized());
  mvc.perform(post("/auth/refresh").contentType("application/json").content(json.createObjectNode().put("refreshToken",second.get("refreshToken").asText()).toString())).andExpect(status().isUnauthorized());
 }
 @Test void logoutRevokesBothTokensAndIsolatesDevices() throws Exception {
  var one=login(); var other=login();
  mvc.perform(post("/auth/logout").header("Authorization","Bearer "+one.get("accessToken").asText())).andExpect(status().isNoContent());
  mvc.perform(get("/api/users").header("Authorization","Bearer "+one.get("accessToken").asText())).andExpect(status().isUnauthorized());
  mvc.perform(post("/auth/refresh").contentType("application/json").content(json.createObjectNode().put("refreshToken",one.get("refreshToken").asText()).toString())).andExpect(status().isUnauthorized());
  mvc.perform(get("/api/users").header("Authorization","Bearer "+other.get("accessToken").asText())).andExpect(status().isOk());
  mvc.perform(post("/auth/logout")).andExpect(status().isUnauthorized());
 }
 @Test void rotationInvalidatesOldAccess() throws Exception {
  var one=login(); var two=refresh(one.get("refreshToken").asText());
  mvc.perform(get("/api/users").header("Authorization","Bearer "+one.get("accessToken").asText())).andExpect(status().isUnauthorized());
  mvc.perform(get("/api/users").header("Authorization","Bearer "+two.get("accessToken").asText())).andExpect(status().isOk());
 }
 @Test void disabledUserCannotUseEitherToken() throws Exception {
  var one=login(); var u=users.findByEmail("review@example.com").orElseThrow();u.setIsActive(0);users.save(u);
  mvc.perform(get("/api/users").header("Authorization","Bearer "+one.get("accessToken").asText())).andExpect(status().isUnauthorized());
  mvc.perform(post("/auth/refresh").contentType("application/json").content(json.createObjectNode().put("refreshToken",one.get("refreshToken").asText()).toString())).andExpect(status().isUnauthorized());
 }
 @Test void registrationAndRoleProtection() throws Exception {
  var response=mvc.perform(post("/auth/register").contentType("application/json").content("{\"name\":\"Volunteer\",\"email\":\"volunteer@example.com\",\"password\":\"StrongPassword123!\"}"))
    .andExpect(status().isCreated()).andReturn().getResponse();
  var tokens=json.readTree(response.getContentAsString());String access=tokens.get("accessToken").asText();
  var volunteer=users.findByEmail("volunteer@example.com").orElseThrow();
  assertThat(encoder.matches("StrongPassword123!",volunteer.getPassword())).isTrue();
  assertThat(json.writeValueAsString(volunteer)).doesNotContain("password",volunteer.getPassword());
  mvc.perform(patch("/api/users/"+volunteer.getId()).header("Authorization","Bearer "+access).contentType("application/json").content("{\"role\":\"COORDINATOR\"}")).andExpect(status().isForbidden());
  mvc.perform(post("/auth/register").contentType("application/json").content("{\"name\":\"Volunteer\",\"email\":\"volunteer@example.com\",\"password\":\"StrongPassword123!\"}")).andExpect(status().isConflict());
 }
 @Test void bearerWriteNeedsNoCsrfAndBasicIsDisabled() throws Exception {
  var pair=login(); Long id=users.findByEmail("review@example.com").orElseThrow().getId();
  mvc.perform(patch("/api/users/"+id).header("Authorization","Bearer "+pair.get("accessToken").asText()).contentType("application/json").content("{\"name\":\"Updated\"}")).andExpect(status().isOk());
  String basic=java.util.Base64.getEncoder().encodeToString("review@example.com:SecurePassword123!".getBytes(java.nio.charset.StandardCharsets.UTF_8));
  mvc.perform(get("/api/users").header("Authorization","Basic "+basic)).andExpect(status().isUnauthorized());
 }
}
