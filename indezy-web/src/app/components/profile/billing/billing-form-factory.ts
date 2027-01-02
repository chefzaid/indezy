import { FormBuilder, FormControl, FormGroup, Validators } from '@angular/forms';
import { DeclarationFrequency, LegalForm, MicroActivity, VatRegime } from '../../../models';
import { billingId } from '../../../shared/utils/billing-validators';

export const COMPANY_LEGAL_FORMS: readonly LegalForm[] = ['EURL', 'SASU', 'SARL', 'SAS'];

export interface BillingIdentityFormControls {
  legalName: FormControl<string | null>;
  legalForm: FormControl<LegalForm | null>;
  siret: FormControl<string | null>;
  vatExempt: FormControl<boolean | null>;
  vatNumber: FormControl<string | null>;
  vatRate: FormControl<number | null>;
  shareCapital: FormControl<number | null>;
  registration: FormControl<string | null>;
  address: FormControl<string | null>;
  iban: FormControl<string | null>;
  bic: FormControl<string | null>;
  paymentTermDays: FormControl<number | null>;
  invoicePrefix: FormControl<string | null>;
  latePaymentRate: FormControl<number | null>;
  microActivity: FormControl<MicroActivity | null>;
  incomeTaxDischarge: FormControl<boolean | null>;
  declarationFrequency: FormControl<DeclarationFrequency | null>;
  ownContributionRate: FormControl<number | null>;
  managerPay: FormControl<number | null>;
  managerDividends: FormControl<number | null>;
  accidentRate: FormControl<number | null>;
  incomeTaxFrequency: FormControl<DeclarationFrequency | null>;
  vatRegime: FormControl<VatRegime | null>;
  quoteTerms: FormControl<string | null>;
  accentColor: FormControl<string | null>;
  header: FormControl<string | null>;
  font: FormControl<'SANS' | 'SERIF' | 'CUSTOM' | null>;
  theme: FormControl<'SIMPLE' | 'MODERN' | 'CLASSIC' | null>;
  quoteTheme: FormControl<'SIMPLE' | 'MODERN' | 'CLASSIC' | null>;
  quoteAccentColor: FormControl<string | null>;
  letterheadTop: FormControl<number | null>;
  letterheadBottom: FormControl<number | null>;
  footer: FormControl<string | null>;
  footerCenter: FormControl<string | null>;
  footerRight: FormControl<string | null>;
  pageHeaderLeft: FormControl<string | null>;
  pageHeaderRight: FormControl<string | null>;
  logoPlacement: FormControl<'LEFT' | 'CENTER' | 'RIGHT' | null>;
  logoSize: FormControl<'SMALL' | 'MEDIUM' | 'LARGE' | null>;
  invoiceNotes: FormControl<string | null>;
  quoteNotes: FormControl<string | null>;
}

export type BillingIdentityForm = FormGroup<BillingIdentityFormControls>;

/** Builds the typed reactive form for a workspace's billing identity and document styling. */
export function createBillingIdentityForm(fb: FormBuilder): BillingIdentityForm {
  return fb.group({
    legalName: ['', [Validators.maxLength(120)]],
    legalForm: [null as LegalForm | null],
    siret: ['', [billingId('siret')]],
    vatExempt: [true],
    vatNumber: ['', [billingId('vatNumber')]],
    vatRate: [20 as number | null, [Validators.min(0), Validators.max(30)]],
    shareCapital: [null as number | null, [Validators.min(0)]],
    registration: ['', [Validators.maxLength(120)]],
    address: ['', [Validators.maxLength(300)]],
    iban: ['', [billingId('iban')]],
    bic: ['', [billingId('bic')]],
    paymentTermDays: [30 as number | null, [Validators.min(0), Validators.max(60)]],
    invoicePrefix: ['F', [Validators.pattern(/^[A-Za-z0-9-]{0,10}$/)]],
    latePaymentRate: [null as number | null, [Validators.min(0), Validators.max(100)]],
    microActivity: ['BNC_SSI' as MicroActivity],
    incomeTaxDischarge: [false],
    declarationFrequency: ['MONTHLY' as DeclarationFrequency],
    ownContributionRate: [null as number | null, [Validators.min(0), Validators.max(100)]],
    managerPay: [null as number | null, [Validators.min(0), Validators.max(10_000_000)]],
    managerDividends: [null as number | null, [Validators.min(0), Validators.max(10_000_000)]],
    accidentRate: [null as number | null, [Validators.min(0), Validators.max(20)]],
    incomeTaxFrequency: ['MONTHLY' as DeclarationFrequency],
    vatRegime: ['SIMPLIFIED' as VatRegime],
    quoteTerms: ['', Validators.maxLength(20000)],
    accentColor: [''],
    header: ['', Validators.maxLength(150)],
    font: ['SANS' as 'SANS' | 'SERIF' | 'CUSTOM'],
    theme: ['SIMPLE' as 'SIMPLE' | 'MODERN' | 'CLASSIC'],
    quoteTheme: [null as 'SIMPLE' | 'MODERN' | 'CLASSIC' | null],
    quoteAccentColor: [''],
    letterheadTop: [null as number | null, [Validators.min(0), Validators.max(120)]],
    letterheadBottom: [null as number | null, [Validators.min(0), Validators.max(120)]],
    footer: ['', Validators.maxLength(200)],
    footerCenter: ['', Validators.maxLength(200)],
    footerRight: ['', Validators.maxLength(200)],
    pageHeaderLeft: ['', Validators.maxLength(200)],
    pageHeaderRight: ['', Validators.maxLength(200)],
    logoPlacement: ['LEFT' as 'LEFT' | 'CENTER' | 'RIGHT'],
    logoSize: ['MEDIUM' as 'SMALL' | 'MEDIUM' | 'LARGE'],
    invoiceNotes: ['', Validators.maxLength(2000)],
    quoteNotes: ['', Validators.maxLength(2000)]
  });
}

export function isCompanyLegalForm(legalForm: LegalForm | null | undefined): boolean {
  return !!legalForm && COMPANY_LEGAL_FORMS.includes(legalForm);
}

export function hasIncomeTaxInstalments(legalForm: LegalForm | null | undefined, discharge: boolean | null | undefined): boolean {
  return (legalForm === 'MICRO_ENTREPRISE' || legalForm === 'EI') && !discharge;
}
