package com.jio.productinventory.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;
import lombok.*;

import java.time.LocalDate;

/**
 * Request body for PATCH /product/{id}/resumeDate.
 * The future-date and 90-day rules are business rules validated in
 * ProductService#extendPause, not here.
 */
@Data @NoArgsConstructor @AllArgsConstructor @Builder
public class ResumeDateUpdateDto {

    @NotNull(message = "resumeDate is required")
    @JsonProperty("resumeDate")
    private LocalDate resumeDate;
}
