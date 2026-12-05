package com.railgo.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.*;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StationDto {
    private Long id;

    @NotBlank(message = "Station code is required")
    @Size(min = 2, max = 10, message = "Station code must be 2 to 10 characters")
    private String code;

    @NotBlank(message = "Station name is required")
    private String name;

    @NotBlank(message = "City is required")
    private String city;

    @NotBlank(message = "State is required")
    private String state;

    @Builder.Default
    private Boolean active = true;

    private Long referencedTrainCount;
}
