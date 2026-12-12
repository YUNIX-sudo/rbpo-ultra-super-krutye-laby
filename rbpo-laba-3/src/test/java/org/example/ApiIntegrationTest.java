package org.example;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.dto.*;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@Testcontainers
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class ApiIntegrationTest {

    private static final String APP_PASSWORD = UUID.randomUUID().toString();
    private static final String READER_PASSWORD = UUID.randomUUID().toString();

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("lab3_test")
            .withUsername("test_admin")
            .withPassword(UUID.randomUUID().toString())
            .withEnv("DB_USER", "test_app")
            .withEnv("DB_PASSWORD", APP_PASSWORD)
            .withEnv("DB_READONLY_USER", "test_reader")
            .withEnv("DB_READONLY_PASSWORD", READER_PASSWORD)
            .withCopyFileToContainer(MountableFile.forClasspathResource("db/init.sql"),
                    "/docker-entrypoint-initdb.d/10-init.sql");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", () -> "test_app");
        properties.add("spring.datasource.password", () -> APP_PASSWORD);
    }


    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    @Order(1)
    void testUserOperations() throws Exception {
        UserRequest createReq = new UserRequest("Иван Иванов", "ivan@example.com", "COORDINATOR");
        String userJson = mockMvc.perform(post("/api/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createReq)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").exists())
                .andExpect(jsonPath("$.name").value("Иван Иванов"))
                .andExpect(jsonPath("$.email").value("ivan@example.com"))
                .andExpect(jsonPath("$.createdAt").exists())
                .andReturn().getResponse().getContentAsString();

        UserDto createdUser = objectMapper.readValue(userJson, UserDto.class);
        Long userId = createdUser.getId();

        mockMvc.perform(get("/api/users"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(greaterThanOrEqualTo(1))));

        mockMvc.perform(get("/api/users/" + userId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(userId))
                .andExpect(jsonPath("$.name").value("Иван Иванов"));

        UserRequest patchReq = new UserRequest("Иван Петров", null, null);
        mockMvc.perform(patch("/api/users/" + userId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(patchReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(userId))
                .andExpect(jsonPath("$.name").value("Иван Петров"))
                .andExpect(jsonPath("$.email").value("ivan@example.com"));

        mockMvc.perform(delete("/api/users/" + userId))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/users/" + userId))
                .andExpect(status().isNotFound());
    }

    @Test
    @Order(2)
    void testCascadeDeleteChain() throws Exception {
        UserRequest coordReq = new UserRequest("Координатор", "coord@example.com", "COORDINATOR");
        String coordJson = mockMvc.perform(post("/api/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(coordReq)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        Long coordId = objectMapper.readValue(coordJson, UserDto.class).getId();

        UserRequest volReq = new UserRequest("Волонтёр", "vol@example.com", "VOLUNTEER");
        String volJson = mockMvc.perform(post("/api/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(volReq)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        Long volId = objectMapper.readValue(volJson, UserDto.class).getId();

        VolunteerCampaignRequest campReq = new VolunteerCampaignRequest(
                "Помощь приюту",
                LocalDate.of(2026, 11, 1),
                LocalDate.of(2026, 11, 10),
                coordId,
                "ACTIVE"
        );
        String campJson = mockMvc.perform(post("/api/volunteer-campaigns")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(campReq)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        Long campId = objectMapper.readValue(campJson, VolunteerCampaignDto.class).getId();

        VolunteerTaskRequest taskReq = new VolunteerTaskRequest(
                campId,
                "Выгул собак",
                5,
                LocalDateTime.of(2026, 11, 2, 10, 0),
                3
        );
        String taskJson = mockMvc.perform(post("/api/volunteer-tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(taskReq)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        Long taskId = objectMapper.readValue(taskJson, VolunteerTaskDto.class).getId();

        VolunteerResponseRequest respReq = new VolunteerResponseRequest(taskId, volId, "APPROVED");
        String respJson = mockMvc.perform(post("/api/volunteer-responses")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(respReq)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        Long respId = objectMapper.readValue(respJson, VolunteerResponseDto.class).getId();

        ParticipationReportRequest repReq = new ParticipationReportRequest(respId, 3, "CONFIRMED");
        String repJson = mockMvc.perform(post("/api/participation-reports")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(repReq)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        Long repId = objectMapper.readValue(repJson, ParticipationReportDto.class).getId();

        mockMvc.perform(get("/api/volunteer-campaigns/" + campId)).andExpect(status().isOk());
        mockMvc.perform(get("/api/volunteer-tasks/" + taskId)).andExpect(status().isOk());
        mockMvc.perform(get("/api/volunteer-responses/" + respId)).andExpect(status().isOk());
        mockMvc.perform(get("/api/participation-reports/" + repId)).andExpect(status().isOk());

        mockMvc.perform(delete("/api/volunteer-campaigns/" + campId))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/volunteer-campaigns/" + campId)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/volunteer-tasks/" + taskId)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/volunteer-responses/" + respId)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/participation-reports/" + repId)).andExpect(status().isNotFound());
    }

    @Test
    @Order(3)
    void testServerTimeGeneration() throws Exception {
        UserRequest userReq = new UserRequest("Сервер Тайм", "time@example.com", "VOLUNTEER");
        mockMvc.perform(post("/api/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(userReq)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.createdAt").isNotEmpty());
    }

    private <T> T create(String path, Object request, Class<T> type) throws Exception {
        String response = mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return objectMapper.readValue(response, type);
    }

    private Long user(String role) throws Exception {
        return create("/api/users", new UserRequest("Test", UUID.randomUUID() + "@example.com", role),
                UserDto.class).getId();
    }

    private record Scenario(Long coordinator, Long volunteer, Long campaign, Long task,
                            Long response, Long report) {}

    private Scenario scenario() throws Exception {
        Long coordinator = user("COORDINATOR");
        Long volunteer = user("VOLUNTEER");
        Long campaign = create("/api/volunteer-campaigns", new VolunteerCampaignRequest(
                "Test campaign", LocalDate.now().minusDays(2), LocalDate.now().plusDays(2),
                coordinator, "ACTIVE"), VolunteerCampaignDto.class).getId();
        Long task = create("/api/volunteer-tasks", new VolunteerTaskRequest(campaign, "Test task", 5,
                LocalDateTime.now(), 3), VolunteerTaskDto.class).getId();
        String responseJson = mockMvc.perform(post("/api/volunteer-responses/register")
                        .param("taskId", task.toString()).param("volunteerId", volunteer.toString()))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("REGISTERED"))
                .andReturn().getResponse().getContentAsString();
        Long response = objectMapper.readValue(responseJson, VolunteerResponseDto.class).getId();
        Long report = create("/api/participation-reports", new ParticipationReportRequest(response, 3, "PENDING"),
                ParticipationReportDto.class).getId();
        return new Scenario(coordinator, volunteer, campaign, task, response, report);
    }

    @Test
    void confirmationUpdatesReportAndResponse() throws Exception {
        Scenario s = scenario();
        mockMvc.perform(post("/api/participation-reports/" + s.report + "/confirm").param("status", "CONFIRMED"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.confirmationStatus").value("CONFIRMED"));
        mockMvc.perform(get("/api/volunteer-responses/" + s.response))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));
    }

    @Test
    void deactivationCancelsOnlyUnfinishedResponses() throws Exception {
        Scenario s = scenario();
        mockMvc.perform(post("/api/participation-reports/" + s.report + "/confirm").param("status", "CONFIRMED"))
                .andExpect(status().isOk());
        String pending = mockMvc.perform(post("/api/volunteer-responses/register")
                        .param("taskId", s.task.toString()).param("volunteerId", s.volunteer.toString()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        Long pendingId = objectMapper.readValue(pending, VolunteerResponseDto.class).getId();
        mockMvc.perform(post("/api/users/" + s.volunteer + "/deactivate")).andExpect(status().isOk());
        mockMvc.perform(get("/api/users/" + s.volunteer)).andExpect(jsonPath("$.role").value("DEACTIVATED"));
        mockMvc.perform(get("/api/volunteer-responses/" + pendingId)).andExpect(jsonPath("$.status").value("CANCELLED"));
        mockMvc.perform(get("/api/volunteer-responses/" + s.response)).andExpect(jsonPath("$.status").value("COMPLETED"));
        mockMvc.perform(post("/api/volunteer-responses/register")
                        .param("taskId", s.task.toString()).param("volunteerId", s.volunteer.toString()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void finishedCampaignRejectsRegistration() throws Exception {
        Scenario s = scenario();
        mockMvc.perform(post("/api/volunteer-campaigns/" + s.campaign + "/finish"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("FINISHED"));
        mockMvc.perform(post("/api/volunteer-responses/register")
                        .param("taskId", s.task.toString()).param("volunteerId", s.volunteer.toString()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void coordinatorAssignmentChecksRole() throws Exception {
        Scenario s = scenario();
        Long replacement = user("COORDINATOR");
        mockMvc.perform(post("/api/volunteer-campaigns/" + s.campaign + "/assign-coordinator/" + replacement))
                .andExpect(status().isOk()).andExpect(jsonPath("$.coordinatorId").value(replacement));
        mockMvc.perform(post("/api/volunteer-campaigns/" + s.campaign + "/assign-coordinator/" + s.volunteer))
                .andExpect(status().isBadRequest());
    }

    private Connection connect(String username, String password) throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), username, password);
    }

    private void denied(Connection connection, String sql) {
        assertThatThrownBy(() -> { try (var statement = connection.createStatement()) { statement.execute(sql); } })
                .isInstanceOf(SQLException.class)
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("42501"));
    }

    @Test
    void databaseRolesHaveDifferentPrivileges() throws Exception {
        try (Connection reader = connect("test_reader", READER_PASSWORD);
             Connection app = connect("test_app", APP_PASSWORD)) {
            try (var statement = reader.createStatement(); var rows = statement.executeQuery("SELECT count(*) FROM users")) {
                assertThat(rows.next()).isTrue();
            }
            denied(reader, "INSERT INTO users (name, email, role) VALUES ('Denied', 'denied@example.com', 'VOLUNTEER')");
            denied(reader, "UPDATE users SET name = 'Denied'");
            denied(reader, "DELETE FROM users");
            denied(reader, "CREATE TABLE public.denied_reader (id BIGINT)");
            denied(app, "CREATE TABLE public.denied_app (id BIGINT)");
            denied(app, "ALTER TABLE users ADD COLUMN denied TEXT");
            denied(app, "DROP TABLE participation_reports");
            denied(app, "CREATE ROLE denied_role");
        }
        // All HTTP tests above connect as test_app and exercise its CRUD/sequence privileges.
    }

    @Test
    void foreignKeysAndOneToOneAreEnforcedByPostgres() throws Exception {
        Scenario s = scenario();
        try (Connection app = connect("test_app", APP_PASSWORD)) {
            for (String sql : new String[] {
                    "INSERT INTO volunteer_campaigns (title, coordinator_id) VALUES ('Invalid', -1)",
                    "INSERT INTO volunteer_tasks (title, campaign_id) VALUES ('Invalid', -1)",
                    "INSERT INTO volunteer_responses (task_id, volunteer_id) VALUES (-1, " + s.volunteer + ")",
                    "INSERT INTO volunteer_responses (task_id, volunteer_id) VALUES (" + s.task + ", -1)",
                    "INSERT INTO participation_reports (response_id) VALUES (-1)"}) {
                assertThatThrownBy(() -> { try (var statement = app.createStatement()) { statement.execute(sql); } })
                        .isInstanceOf(SQLException.class)
                        .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("23503"));
            }
            assertThatThrownBy(() -> {
                try (var statement = app.createStatement()) {
                    statement.execute("INSERT INTO participation_reports (response_id) VALUES (" + s.response + ")");
                }
            }).isInstanceOf(SQLException.class)
                    .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("23505"));
        }
    }

    @Test
    void confirmationRollsBackBothTablesIfDatabaseRejectsReport() throws Exception {
        Scenario s = scenario();
        try (Connection admin = connect(POSTGRES.getUsername(), POSTGRES.getPassword());
             var statement = admin.createStatement()) {
            statement.execute("CREATE FUNCTION fail_test_confirmation() RETURNS trigger LANGUAGE plpgsql AS $$ " +
                    "BEGIN IF NEW.id = " + s.report + " AND NEW.confirmation_status = 'CONFIRMED' THEN " +
                    "RAISE EXCEPTION 'Test rollback' USING ERRCODE = '23514'; END IF; RETURN NEW; END $$");
            statement.execute("CREATE TRIGGER fail_test_confirmation BEFORE UPDATE ON participation_reports " +
                    "FOR EACH ROW EXECUTE FUNCTION fail_test_confirmation()");
            try {
                mockMvc.perform(post("/api/participation-reports/" + s.report + "/confirm").param("status", "CONFIRMED"))
                        .andExpect(status().isConflict());
                mockMvc.perform(get("/api/participation-reports/" + s.report))
                        .andExpect(jsonPath("$.confirmationStatus").value("PENDING"));
                mockMvc.perform(get("/api/volunteer-responses/" + s.response))
                        .andExpect(jsonPath("$.status").value("REGISTERED"));
            } finally {
                statement.execute("DROP TRIGGER fail_test_confirmation ON participation_reports");
                statement.execute("DROP FUNCTION fail_test_confirmation()");
            }
        }
    }
}
