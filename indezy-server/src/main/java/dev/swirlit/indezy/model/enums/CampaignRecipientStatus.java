package dev.swirlit.indezy.model.enums;

/** Per-contact state inside a multi-step prospection sequence. */
public enum CampaignRecipientStatus {
    ACTIVE,
    REPLIED,
    PAUSED,
    COMPLETED,
    OPTED_OUT,
    STOPPED_DNC
}
