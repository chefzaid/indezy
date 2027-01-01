package dev.swirlit.indezy.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

/** The contact who validates a mission's activity reports; null forgets it. */
@Data
@NoArgsConstructor
public class ActivityReportValidatorRequest {

    private Long contactId;
    private Long secondaryContactId;
    private Long version;
}
