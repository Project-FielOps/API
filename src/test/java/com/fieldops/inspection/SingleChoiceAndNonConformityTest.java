package com.fieldops.inspection;

import com.fasterxml.jackson.databind.JsonNode;
import com.fieldops.support.IntegrationTest;
import com.fieldops.support.TestUsers;
import com.fieldops.user.domain.Role;
import com.fieldops.user.domain.User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Escolha única (o painel e o app enviam a opção em valueText) e edição/status de não
 * conformidades pelas rotas aninhadas na inspeção.
 */
class SingleChoiceAndNonConformityTest extends IntegrationTest {

    @Autowired
    private TestUsers testUsers;

    private String supervisorToken;
    private String technicianToken;
    private String templateId;
    private String sectionId;

    private JsonNode setUp(String prefix) throws Exception {
        User admin = testUsers.create(prefix + "-admin@fieldops.local", Role.ADMIN);
        User supervisor = testUsers.create(prefix + "-sup@fieldops.local", Role.SUPERVISOR);
        User technician = testUsers.create(prefix + "-tech@fieldops.local", Role.TECHNICIAN);
        String adminToken = login(admin.getEmail());
        supervisorToken = login(supervisor.getEmail());
        technicianToken = login(technician.getEmail());

        String clientId = call(post("/api/v1/clients"), adminToken, "{\"name\":\"Cliente " + prefix + "\"}", 201).get("id").asText();
        String siteId = call(post("/api/v1/clients/%s/sites".formatted(clientId)), adminToken, "{\"name\":\"Planta\"}", 201).get("id").asText();
        templateId = call(post("/api/v1/inspection-templates"), supervisorToken,
                "{\"title\":\"Checklist " + prefix + "\",\"category\":\"Geral\"}", 201).get("id").asText();
        sectionId = call(post("/api/v1/inspection-templates/%s/sections".formatted(templateId)), supervisorToken,
                "{\"title\":\"Geral\",\"displayOrder\":1}", 201).get("id").asText();
        call(post(itemsUrl()), supervisorToken,
                "{\"title\":\"State\",\"responseType\":\"SINGLE_CHOICE\",\"required\":true,\"optionsJson\":\"[\\\"Good\\\",\\\"Bad\\\"]\",\"displayOrder\":1}", 201);
        call(post("/api/v1/inspection-templates/%s/publish".formatted(templateId)), supervisorToken, null, 200);

        JsonNode inspection = call(post("/api/v1/inspections"), supervisorToken, """
                {"templateId":"%s","clientId":"%s","siteId":"%s","technicianId":"%s","supervisorId":"%s",
                 "title":"Inspeção %s","priority":"HIGH","scheduledFor":"%s"}
                """.formatted(templateId, clientId, siteId, technician.getId(), supervisor.getId(), prefix,
                Instant.now().plus(1, ChronoUnit.DAYS)), 201);
        call(post("/api/v1/inspections/%s/start".formatted(inspection.get("id").asText())), technicianToken, null, 200);
        return inspection;
    }

    private String itemsUrl() {
        return "/api/v1/inspection-templates/%s/sections/%s/items".formatted(templateId, sectionId);
    }

    @Test
    void singleChoiceIsAnsweredWithValueTextAndValidatedAgainstOptions() throws Exception {
        JsonNode inspection = setUp("choice");
        String id = inspection.get("id").asText();
        String itemId = inspection.get("items").get(0).get("id").asText();
        String url = "/api/v1/inspections/%s/responses/%s".formatted(id, itemId);

        JsonNode answer = call(put(url), technicianToken, "{\"inspectionItemId\":\"%s\",\"valueText\":\"Good\"}".formatted(itemId), 200);
        assertEquals("Good", answer.get("valueText").asText());

        // Clientes antigos que mandam a opção em valueJson continuam funcionando.
        answer = call(put(url), technicianToken, "{\"inspectionItemId\":\"%s\",\"valueJson\":\"\\\"Bad\\\"\"}".formatted(itemId), 200);
        assertEquals("Bad", answer.get("valueText").asText());
        assertTrue(answer.get("valueJson").isNull());

        JsonNode error = call(put(url), technicianToken, "{\"inspectionItemId\":\"%s\",\"valueText\":\"Maybe\"}".formatted(itemId), 422);
        assertEquals("INVALID_OPTION", error.get("code").asText());

        call(post("/api/v1/inspections/%s/submit".formatted(id)), technicianToken, null, 200);
    }

    @Test
    void singleChoiceItemRequiresOptions() throws Exception {
        setUp("choice-options");
        String draftId = call(post("/api/v1/inspection-templates"), supervisorToken,
                "{\"title\":\"Rascunho\",\"category\":\"Geral\"}", 201).get("id").asText();
        String draftSection = call(post("/api/v1/inspection-templates/%s/sections".formatted(draftId)), supervisorToken,
                "{\"title\":\"Geral\",\"displayOrder\":1}", 201).get("id").asText();
        JsonNode error = call(post("/api/v1/inspection-templates/%s/sections/%s/items".formatted(draftId, draftSection)), supervisorToken,
                "{\"title\":\"Sem opções\",\"responseType\":\"SINGLE_CHOICE\",\"required\":true,\"displayOrder\":2}", 422);
        assertEquals("OPTIONS_REQUIRED", error.get("code").asText());
    }

    @Test
    void nonConformityCanBeEditedAndItsStatusChanged() throws Exception {
        JsonNode inspection = setUp("nc-edit");
        String id = inspection.get("id").asText();
        String ncId = call(post("/api/v1/inspections/%s/non-conformities".formatted(id)), technicianToken,
                "{\"title\":\"Leak\",\"description\":\"Oil leak\",\"severity\":\"HIGH\"}", 201).get("id").asText();
        String ncUrl = "/api/v1/inspections/%s/non-conformities/%s".formatted(id, ncId);

        assertEquals("Leak", call(get(ncUrl), supervisorToken, null, 200).get("title").asText());
        JsonNode edited = call(put(ncUrl), technicianToken, "{\"title\":\"Big leak\",\"description\":\"Oil\",\"severity\":\"MEDIUM\"}", 200);
        assertEquals("Big leak", edited.get("title").asText());
        JsonNode changed = call(patch(ncUrl + "/status"), supervisorToken, "{\"status\":\"RESOLVED\"}", 200);
        assertEquals("RESOLVED", changed.get("status").asText());

        // NC acessada por outra inspeção continua 404.
        call(get("/api/v1/inspections/%s/non-conformities/%s".formatted(java.util.UUID.randomUUID(), ncId)), supervisorToken, null, 404);
    }

    private String login(String email) throws Exception {
        String body = mockMvc.perform(post("/api/v1/auth/login").contentType("application/json")
                        .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, TestUsers.RAW_PASSWORD)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("accessToken").asText();
    }

    private JsonNode call(MockHttpServletRequestBuilder request, String token, String body, int expectedStatus) throws Exception {
        request.header("Authorization", "Bearer " + token);
        if (body != null) request.contentType("application/json").content(body);
        String response = mockMvc.perform(request).andExpect(status().is(expectedStatus))
                .andReturn().getResponse().getContentAsString();
        return response.isBlank() ? objectMapper.createObjectNode() : objectMapper.readTree(response);
    }
}
