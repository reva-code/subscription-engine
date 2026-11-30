package com.jio.productinventory.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.*;

/**
 * Request body for PATCH /product/{id}/pause.
 * resumeDate is kept as a String so the service can map null, missing or
 * unparseable values to RESUME_DATE_REQUIRED. Date rules are validated in
 * ProductService#extendPause.
 */
@Data @NoArgsConstructor @AllArgsConstructor @Builder
public class ExtendPauseRequestDto {

    @JsonProperty("resumeDate")
    private String resumeDate;
}
