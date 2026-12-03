package com.fieldops.template.domain;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Opções de um item SINGLE_CHOICE. Trafegam como string JSON com um array de textos,
 * ex.: {@code ["Bom","Regular","Ruim"]} — o mesmo formato que o painel grava e o app lê.
 */
public final class ChoiceOptions {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ChoiceOptions() {
    }

    /** Lista de opções não vazias; vazia quando o JSON falta, é inválido ou não é um array de textos. */
    public static List<String> parse(String optionsJson) {
        if (optionsJson == null || optionsJson.isBlank()) return List.of();
        try {
            JsonNode node = MAPPER.readTree(optionsJson);
            if (node == null || !node.isArray()) return List.of();
            List<String> options = new ArrayList<>();
            for (JsonNode option : node) {
                if (option.isTextual() && !option.asText().isBlank()) options.add(option.asText());
            }
            return options;
        } catch (Exception e) {
            return List.of();
        }
    }

    /**
     * Valor escolhido enviado em {@code valueJson} por clientes antigos: aceita uma string JSON
     * ({@code "Regular"}) ou o texto puro.
     */
    public static Optional<String> fromJsonValue(String valueJson) {
        if (valueJson == null || valueJson.isBlank()) return Optional.empty();
        try {
            JsonNode node = MAPPER.readTree(valueJson);
            if (node != null && node.isTextual()) return Optional.of(node.asText());
        } catch (Exception ignored) {
            // não é JSON: trata como o próprio texto
        }
        return Optional.of(valueJson);
    }
}
