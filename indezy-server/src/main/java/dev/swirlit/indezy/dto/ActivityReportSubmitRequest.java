package dev.swirlit.indezy.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

/** Sending a report for validation, with the contact who validates the mission's reports when it changes or is first chosen. */
@Data
@NoArgsConstructor
public class ActivityReportSubmitRequest {

    /** One of the workspace's contacts with an email address; null keeps the mission's validator. */
    private Long validatorContactId;
    /** Optional second validator contact with an email address. */
    private Long secondaryValidatorContactId;
    /** Optional optimistic-lock version of the activity report being submitted. */
    private Long version;
}
