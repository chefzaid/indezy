package dev.swirlit.indezy.model.enums;

/** How a dossier de compétences is laid out. */
public enum DossierStyle {
    /** The French dossier de compétences: room around each section, every mission in full. */
    CLASSIC,
    /** Tighter, for one or two pages: smaller type, the 8 latest missions, each description cut at 300 characters. */
    COMPACT,
    /** Two columns: who and the missions on the right, the contact, skills, languages, certifications and education in a tinted column on the left. */
    MODERN
}
