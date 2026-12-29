/** A section of a help article, by the id its heading gets in each language (see `headingId`). */
export interface HelpTopic {
  article: string;
  section: { en: string; fr: string };
}

/** The settings explained by a small help link beside them, each opening its section of the help in the panel. */
export const HELP_TOPICS = {
  billingIdentity: { article: 'invoices-quotes', section: { en: 'complete-your-billing-identity', fr: 'completer-votre-identite-de-facturation' } },
  facturX: { article: 'invoices-quotes', section: { en: 'factur-x', fr: 'factur-x' } },
  documentTemplates: { article: 'document-templates', section: { en: 'upload-a-template', fr: 'envoyer-un-modele' } },
  emailTemplates: { article: 'documents', section: { en: 'email-templates-and-their-variables', fr: 'modeles-d-e-mails-et-leurs-variables' } },
  compliancePack: { article: 'documents', section: { en: 'share-a-pack-with-an-esn-through-a-link', fr: 'partager-un-dossier-avec-une-esn-par-lien' } },
  apiTokens: { article: 'account', section: { en: 'api-tokens', fr: 'jetons-d-api' } },
  webhooks: { article: 'account', section: { en: 'webhooks', fr: 'webhooks' } },
  bookingLink: { article: 'calendar', section: { en: 'set-up-your-booking-link', fr: 'creer-votre-lien-de-reservation' } },
  offerFilters: { article: 'offers', section: { en: 'filter-and-sort', fr: 'filtrer-et-trier' } },
  companyReputation: { article: 'network', section: { en: 'company-esn-reputation-hub', fr: 'annuaire-reputation-clients-esn' } },
  recurringExpenses: { article: 'invoices-quotes', section: { en: 'recurring-expenses-receipt-forwarding', fr: 'frais-recurrents-et-transfert-de-justificatifs' } }
} satisfies Record<string, HelpTopic>;

export type HelpTopicKey = keyof typeof HELP_TOPICS;
