package com.fieldops.equipment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fieldops.support.IntegrationTest;
import com.fieldops.support.TestUsers;
import com.fieldops.user.domain.Role;
import com.fieldops.user.domain.User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.hamcrest.Matchers.matchesPattern;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class EquipmentControllerIntegrationTest extends IntegrationTest {

    @Autowired
    private TestUsers testUsers;

    @Test
    void generatesPersistsAndResolvesQrCodeWhenCreateOmitsIt() throws Exception {
        User admin = testUsers.create("equipment-qr-admin@fieldops.local", Role.ADMIN);
        String token = login(admin.getEmail());
        String clientId = createClient(token);
        String siteId = createSite(token, clientId);

        String response = mockMvc.perform(post("/api/v1/sites/{siteId}/equipment", siteId)
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("""
                                {"name":"Generated QR Equipment","assetNumber":"QR-TEST-01","qrCode":""}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Generated QR Equipment"))
                .andExpect(jsonPath("$.qrCode").value(matchesPattern("EQ-[A-F0-9]{12}")))
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode created = objectMapper.readTree(response);
        String equipmentId = created.get("id").asText();
        String qrCode = created.get("qrCode").asText();
        assertNotNull(qrCode);

        mockMvc.perform(get("/api/v1/equipment/by-qr/{qrCode}", qrCode)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(equipmentId))
                .andExpect(jsonPath("$.qrCode").value(qrCode));

        mockMvc.perform(put("/api/v1/equipment/{id}", equipmentId)
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("""
                                {"name":"Generated QR Equipment Updated","qrCode":""}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.qrCode").value(qrCode));

        mockMvc.perform(get("/api/v1/equipment/by-qr/{qrCode}", qrCode)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Generated QR Equipment Updated"));
    }

    @Test
    void rejectsDuplicateExplicitQrCode() throws Exception {
        User admin = testUsers.create("equipment-duplicate-qr-admin@fieldops.local", Role.ADMIN);
        String token = login(admin.getEmail());
        String clientId = createClient(token);
        String siteId = createSite(token, clientId);
        String body = """
                {"name":"First Equipment","assetNumber":"QR-TEST-02","qrCode":"QR-DUPLICATE-01"}
                """;

        mockMvc.perform(post("/api/v1/sites/{siteId}/equipment", siteId)
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/sites/{siteId}/equipment", siteId)
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("""
                                {"name":"Second Equipment","assetNumber":"QR-TEST-03","qrCode":"QR-DUPLICATE-01"}
                                """))
                .andExpect(status().isConflict());
    }

    private String login(String email) throws Exception {
        String body = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType("application/json")
                        .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, TestUsers.RAW_PASSWORD)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readTree(body).get("accessToken").asText();
    }

    private String createClient(String token) throws Exception {
        String response = mockMvc.perform(post("/api/v1/clients")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"name\":\"QR Test Client\",\"legalName\":null,\"document\":null,\"email\":null,\"phone\":null}"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readTree(response).get("id").asText();
    }

    private String createSite(String token, String clientId) throws Exception {
        String response = mockMvc.perform(post("/api/v1/clients/{clientId}/sites", clientId)
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"name\":\"QR Test Site\",\"description\":null,\"addressLine\":null,\"city\":null,\"state\":null,\"postalCode\":null,\"latitude\":null,\"longitude\":null,\"contactName\":null,\"contactPhone\":null}"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readTree(response).get("id").asText();
    }
}
