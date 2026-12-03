package com.fieldops.equipment.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public record EquipmentUpsertRequest(
        @NotBlank(message = "name is required") String name,
        String assetNumber,
        String serialNumber,
        String manufacturer,
        String model,
        String description,
        @Size(max = 255, message = "qrCode must contain at most 255 characters") String qrCode,
        LocalDate installedAt
) {
}
