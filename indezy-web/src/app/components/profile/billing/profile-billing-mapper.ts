import { BillingIdentity, BlockStyle, BodyBlock } from '../../../models';
import { compactId } from '../../../shared/utils/billing-validators';

/** The contrast ratio of a #RRGGBB colour on white, from 1 to 21, as WCAG measures it (the server checks the same). */
export function contrastOnWhite(hex: string): number {
  if (!/^#[0-9a-fA-F]{6}$/.test(hex)) {
    return 1;
  }
  const linear = (at: number): number => {
    const channel = Number.parseInt(hex.substring(at, at + 2), 16) / 255;
    return channel <= 0.04045 ? channel / 12.92 : Math.pow((channel + 0.055) / 1.055, 2.4);
  };
  const luminance = 0.2126 * linear(1) + 0.7152 * linear(3) + 0.0722 * linear(5);
  return 1.05 / (luminance + 0.05);
}

export interface BillingIdentityMappingState {
  company: boolean;
  ownQuoteStyle: boolean;
  blocks: BodyBlock[];
  signature: boolean;
  blockStyles: Partial<Record<BodyBlock, BlockStyle>>;
  version?: number;
}

/** Converts the reactive form's raw values and design state into the saved `BillingIdentity` payload. */
// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function toBillingIdentity(value: Record<string, any>, state: BillingIdentityMappingState): BillingIdentity {
  return {
    legalName: value['legalName']?.trim() || null,
    legalForm: value['legalForm'],
    siret: compactId(value['siret']) || null,
    vatExempt: !!value['vatExempt'],
    vatNumber: compactId(value['vatNumber'], true) || null,
    vatRate: value['vatRate'],
    shareCapital: state.company ? value['shareCapital'] : null,
    registration: state.company ? value['registration']?.trim() || null : null,
    address: value['address']?.trim() || null,
    iban: compactId(value['iban'], true) || null,
    bic: compactId(value['bic'], true) || null,
    paymentTermDays: value['paymentTermDays'],
    invoicePrefix: value['invoicePrefix']?.trim() || null,
    latePaymentRate: value['latePaymentRate'] ?? null,
    microActivity: value['microActivity'] ?? 'BNC_SSI',
    incomeTaxDischarge: !!value['incomeTaxDischarge'],
    declarationFrequency: value['declarationFrequency'] ?? 'MONTHLY',
    ownContributionRate: value['ownContributionRate'] ?? null,
    managerPay: value['managerPay'] ?? null,
    managerDividends: value['managerDividends'] ?? null,
    accidentRate: value['accidentRate'] ?? null,
    incomeTaxFrequency: value['incomeTaxFrequency'] ?? 'MONTHLY',
    vatRegime: value['vatRegime'] ?? 'SIMPLIFIED',
    quoteTerms: value['quoteTerms']?.trim() || null,
    accentColor: value['accentColor'] || null,
    header: value['header']?.trim() || null,
    font: value['font'] ?? 'SANS',
    theme: value['theme'] ?? 'SIMPLE',
    letterheadTop: value['letterheadTop'] ?? null,
    letterheadBottom: value['letterheadBottom'] ?? null,
    quoteTheme: state.ownQuoteStyle ? value['quoteTheme'] ?? null : null,
    quoteAccentColor: state.ownQuoteStyle ? value['quoteAccentColor'] || null : null,
    bodyBlocks: state.blocks.filter(block => block !== 'SIGNATURE' || state.signature),
    blockStyles: state.blockStyles,
    footer: value['footer']?.trim() || null,
    footerCenter: value['footerCenter']?.trim() || null,
    footerRight: value['footerRight']?.trim() || null,
    pageHeaderLeft: value['pageHeaderLeft']?.trim() || null,
    pageHeaderRight: value['pageHeaderRight']?.trim() || null,
    logoPlacement: value['logoPlacement'] ?? 'LEFT',
    logoSize: value['logoSize'] ?? 'MEDIUM',
    invoiceNotes: value['invoiceNotes']?.trim() || null,
    quoteNotes: value['quoteNotes']?.trim() || null,
    ...(state.version !== undefined ? { version: state.version } : {})
  };
}

/** Projects a `BillingIdentity` response into reactive form reset values. */
export function identityToFormValues(identity: BillingIdentity): Record<string, unknown> {
  return {
    legalName: identity.legalName ?? '', legalForm: identity.legalForm, siret: identity.siret ?? '', vatExempt: identity.vatExempt,
    vatNumber: identity.vatNumber ?? '', vatRate: identity.vatRate, shareCapital: identity.shareCapital,
    registration: identity.registration ?? '', address: identity.address ?? '', iban: identity.iban ?? '', bic: identity.bic ?? '',
    paymentTermDays: identity.paymentTermDays, invoicePrefix: identity.invoicePrefix ?? '',
    latePaymentRate: identity.latePaymentRate ?? null,
    microActivity: identity.microActivity ?? 'BNC_SSI',
    incomeTaxDischarge: !!identity.incomeTaxDischarge,
    declarationFrequency: identity.declarationFrequency ?? 'MONTHLY',
    ownContributionRate: identity.ownContributionRate ?? null,
    managerPay: identity.managerPay ?? null,
    managerDividends: identity.managerDividends ?? null,
    accidentRate: identity.accidentRate ?? null,
    incomeTaxFrequency: identity.incomeTaxFrequency ?? 'MONTHLY',
    vatRegime: identity.vatRegime ?? 'SIMPLIFIED',
    quoteTerms: identity.quoteTerms ?? '',
    accentColor: identity.accentColor ?? '',
    header: identity.header ?? '',
    font: identity.font ?? 'SANS',
    theme: identity.theme ?? 'SIMPLE',
    letterheadTop: identity.letterheadTop ?? null,
    letterheadBottom: identity.letterheadBottom ?? null,
    quoteTheme: identity.quoteTheme ?? null,
    quoteAccentColor: identity.quoteAccentColor ?? '',
    footer: identity.footer ?? '',
    footerCenter: identity.footerCenter ?? '',
    footerRight: identity.footerRight ?? '',
    pageHeaderLeft: identity.pageHeaderLeft ?? '',
    pageHeaderRight: identity.pageHeaderRight ?? '',
    logoPlacement: identity.logoPlacement ?? 'LEFT',
    logoSize: identity.logoSize ?? 'MEDIUM',
    invoiceNotes: identity.invoiceNotes ?? '',
    quoteNotes: identity.quoteNotes ?? ''
  };
}
