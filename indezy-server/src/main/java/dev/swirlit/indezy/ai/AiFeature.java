package dev.swirlit.indezy.ai;

/** What an AI request was for, as its usage is counted. */
public enum AiFeature {
    /** A job posting read into an opportunity's fields. */
    POSTING,
    /** A message to a contact drafted or polished. */
    MESSAGE,
    /** An opportunity weighed against the profile. */
    FIT,
    /** A conversation about an opportunity. */
    CHAT,
    /** A feed offer's verdict and deal-breakers. */
    TRIAGE,
    /** The dossier de compétences tailored to an opportunity. */
    DOSSIER,
    /** A daily rate suggested for an opportunity being written. */
    RATE,
    /** A rate negotiation prepared for an opportunity. */
    NEGOTIATION,
    /** An interview prepared for an opportunity. */
    INTERVIEW,
    /** The workspace's opportunities and notes searched by meaning. */
    SEARCH,
    /** An expense's receipt read to prefill it. */
    RECEIPT,
    /** A fiscal/status simulation reviewed for traps and CPA questions. */
    FISCAL_SIMULATION,
    /** A client/ESN contract or Purchase Order PDF/DOCX analyzed for terms and risk clauses. */
    CONTRACT_ANALYSIS,
    /** A short dictated or pasted call note structured into CRM records. */
    VOICE_CAPTURE,
    /** Weekly mission log entries synthesized into impact bullets for renewal or CV updates. */
    MISSION_LOG_SYNTHESIS,
    /** Consensus brief over >= 3 community reviews of a company or ESN. */
    COMPANY_REPUTATION_SUMMARY,
    /** Defamation-safe, PII-free factual polish of a draft company review. */
    REVIEW_POLISH
}
