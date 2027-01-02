import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, EventEmitter, OnDestroy, OnInit, Output, ViewChild, inject, forwardRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { CdkDragDrop, DragDropModule, moveItemInArray } from '@angular/cdk/drag-drop';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatSelectModule } from '@angular/material/select';
import { MatSlideToggleModule } from '@angular/material/slide-toggle';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subject, Subscription, debounceTime, forkJoin, map, merge, of, switchMap } from 'rxjs';
import { UNSAVED_PART } from '../../../shared/guards/unsaved-changes.guard';



import { BillingIdentity, BlockStyle, BodyBlock, DeclarationFrequency, VatRegime, LEGAL_FORMS, LegalForm, MICRO_ACTIVITIES, MicroActivity, STYLED_BLOCKS, USUAL_BLOCK_STYLE,
  USUAL_BODY_BLOCKS } from '../../../models';
import { BillingService, PreviewPage } from '../../../services/billing/billing.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { billingId } from '../../../shared/utils/billing-validators';
import { fieldError } from '../../../shared/utils/form-errors';
import { HelpLinkComponent } from '../../help/help-link.component';
import { countKey } from '../../../shared/utils/count-key';
import { contrastOnWhite, identityToFormValues, toBillingIdentity } from './profile-billing-mapper';
import { BillingAssetsSectionComponent } from './billing-assets-section.component';
import { BillingDocumentStyleSectionComponent } from './billing-document-style-section.component';

export { contrastOnWhite } from './profile-billing-mapper';

const COMPANIES: LegalForm[] = ['EURL', 'SASU', 'SARL', 'SAS'];

/** The fields of the header and footer zones, which take placeholders. */
type ZoneControl = 'footer' | 'footerCenter' | 'footerRight' | 'pageHeaderLeft' | 'pageHeaderRight';

/** A shown preview is drawn again this long after the last change to the form. */
export const PREVIEW_DELAY_MS = 800;

/** At most this many pages of a preview are drawn. */
export const PREVIEW_MAX_PAGES = 6;

/** The seller's identity on the workspace's invoices: legal name and form, SIRET, VAT, address and bank details. */
@Component({
  selector: 'app-profile-billing',
  providers: [{ provide: UNSAVED_PART, useExisting: forwardRef(() => ProfileBillingComponent) }],
  imports: [BillingAssetsSectionComponent, BillingDocumentStyleSectionComponent, DragDropModule, HelpLinkComponent, ReactiveFormsModule, MatButtonModule, MatCardModule, MatFormFieldModule, MatIconModule, MatInputModule, MatCheckboxModule, MatSelectModule,
    MatSlideToggleModule, TranslateModule],
  templateUrl: './profile-billing.component.html',
  styleUrls: ['./profile-billing.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ProfileBillingComponent implements OnInit, OnDestroy {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  private readonly billing = inject(BillingService);
  private readonly notifications = inject(NotificationService);
  private readonly translate = inject(TranslateService);
  private readonly destroyRef = inject(DestroyRef);

  @ViewChild(BillingAssetsSectionComponent, { static: true }) assets!: BillingAssetsSectionComponent;
  /** Emitted whenever billing identity or assets mutate the shared User row so parent Profile syncs its @Version. */
  @Output() readonly userMutated = new EventEmitter<void>();

  readonly legalForms = LEGAL_FORMS;
  readonly microActivities = MICRO_ACTIVITIES;
  readonly vatRegimes: VatRegime[] = ['SIMPLIFIED', 'NORMAL_MONTHLY', 'NORMAL_QUARTERLY'];
  readonly form = inject(FormBuilder).group({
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
  complete = false;
  saving = false;
  /** Whether the billing identity could not be read: its form stays locked, saved empty it would clear it. */
  unread = false;
  /** Optimistic locking version read from the server, sent back on save. */
  private version?: number;

  get company(): boolean {
    return COMPANIES.includes(this.form.controls.legalForm.value as LegalForm);
  }

  get micro(): boolean {
    return this.form.controls.legalForm.value === 'MICRO_ENTREPRISE';
  }

  /** An EI under the real regime, whose contributions Indezy computes from the profit (its SSI or CIPAV activity asked). */
  get ei(): boolean {
    return this.form.controls.legalForm.value === 'EI';
  }

  /** An EURL, whose majority manager's contributions Indezy computes from the pay and dividends they give. */
  get eurl(): boolean {
    return this.form.controls.legalForm.value === 'EURL';
  }

  /** A SASU, whose president's payslip contributions Indezy computes from the gross pay and the accident-at-work rate given. */
  get sasu(): boolean {
    return this.form.controls.legalForm.value === 'SASU';
  }

  /** Whether the income tax on the activity is paid in instalments: a micro-entreprise or an EI, without the versement libératoire. */
  get incomeTaxInstalments(): boolean {
    const form = this.form.controls.legalForm.value;
    return (form === 'MICRO_ENTREPRISE' || form === 'EI') && !this.form.controls.incomeTaxDischarge.value;
  }

  get portage(): boolean {
    return this.form.controls.legalForm.value === 'PORTAGE';
  }

  get logoUrl(): string | null { return this.assets.logoUrl; }
  get logoId(): number | null { return this.assets.logoId; }
  get uploadingLogo(): boolean { return this.assets.uploadingLogo; }
  get termsFileId(): number | null { return this.assets.termsFileId; }
  set termsFileId(id: number | null) { this.assets.termsFileId = id; }
  get fontFamily(): string | null { return this.assets.fontFamily; }
  get uploadingFont(): boolean { return this.assets.uploadingFont; }
  get uploadingLetterhead(): boolean { return this.assets.uploadingLetterhead; }
  get removingFile(): boolean { return this.assets.removingFile; }
  get letterheadId(): number | null { return this.assets.letterheadId; }
  set letterheadId(id: number | null) { this.assets.letterheadId = id; }

  /** The preview's pages, as object URLs; none until asked. */
  previewUrls: string[] = [];
  /** How many pages the previewed document has (only the first few are drawn). */
  previewPages = 0;
  /** What is previewed: a quote, an invoice, or nothing yet (null). */
  previewQuote: boolean | null = null;
  previewing = false;
  /** The changes the form's values do not carry (the blocks' order and style). */
  private readonly designChanges = new Subject<void>();
  private previewRefresh?: Subscription;
  private previewSub?: Subscription;
  private destroyed = false;
  readonly themes = ['SIMPLE', 'MODERN', 'CLASSIC'] as const;

  ngOnDestroy(): void {
    this.destroyed = true;
    this.previewRefresh?.unsubscribe();
    this.previewSub?.unsubscribe();
    this.revokePreview();
  }

  onAssetVersionChanged(version: number | undefined): void {
    this.version = version;
    this.userMutated.emit();
  }

  /** Syncs the cached optimistic-lock version after sibling Profile tabs mutate the User row without resetting dirty form edits. */
  syncVersion(): void {
    this.billing.identity().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: identity => {
        if (identity?.version !== undefined) {
          this.version = identity.version;
        }
      },
      error: () => undefined
    });
  }

  onAssetFontChanged(font: 'SANS' | 'SERIF' | 'CUSTOM'): void {
    this.form.patchValue({ font });
  }

  uploadLogo(event: Event): void { this.assets.uploadLogo(event); }
  removeLogo(): void { this.assets.removeLogo(); }
  uploadTermsFile(event: Event): void { this.assets.uploadTermsFile(event); }
  openTermsFile(): void { this.assets.openTermsFile(); }
  removeTermsFile(): void { this.assets.removeTermsFile(); }
  uploadLetterhead(event: Event): void { this.assets.uploadLetterhead(event); }
  openLetterhead(): void { this.assets.openLetterhead(); }
  removeLetterhead(): void { this.assets.removeLetterhead(); }
  uploadFont(event: Event): void { this.assets.uploadFont(event); }
  removeFont(): void { this.assets.removeFont(); }

  private showLogo(id: number | null): void { this.assets.showLogo(id); }

  private previewPending = false;

  ngOnInit(): void {
    // A preview once shown follows the form: drawn again shortly after each change.
    this.previewRefresh = merge(this.form.valueChanges, this.designChanges).pipe(debounceTime(PREVIEW_DELAY_MS)).subscribe(() => {
      if (this.previewQuote !== null && this.form.valid) {
        if (this.previewing) {
          this.previewPending = true;
        } else {
          this.preview(this.previewQuote);
        }
      }
    });
    // Kept from being changed until read: saved from the empty form, it would clear the identity.
    this.form.disable({ emitEvent: false });
    this.billing.identity().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: identity => {
        this.show(identity);
        this.form.enable({ emitEvent: false });
      },
      error: () => {
        this.unread = true;
        this.notifications.error('profile.billing.loadError');
      }
    });
  }

  error(field: string): string {
    return fieldError(this.form.get(field), this.translate);
  }

  /** Whether the chosen accent colour is too pale to read on white paper or print (a contrast under 3 to 1). */
  get accentTooPale(): boolean {
    const color = this.form.value.accentColor;
    return !!color && contrastOnWhite(color) < 3;
  }

  /** Whether the quotes have their own colour and layout, the rest shared with the invoices. */
  ownQuoteStyle = false;

  get quoteAccentTooPale(): boolean {
    const color = this.ownQuoteStyle ? this.form.value.quoteAccentColor : null;
    return !!color && contrastOnWhite(color) < 3;
  }

  /** Gives the quotes their own style, starting from the invoices', or takes it back. */
  setOwnQuoteStyle(own: boolean): void {
    this.ownQuoteStyle = own;
    this.form.patchValue(own ? { quoteTheme: this.form.value.theme ?? 'SIMPLE', quoteAccentColor: this.form.value.accentColor ?? '' }
      : { quoteTheme: null, quoteAccentColor: '' });
    this.form.markAsDirty();
  }

  setQuoteAccent(event: Event): void {
    this.form.patchValue({ quoteAccentColor: (event.target as HTMLInputElement).value.toUpperCase() });
    this.form.markAsDirty();
  }

  setAccent(event: Event): void {
    this.form.patchValue({ accentColor: (event.target as HTMLInputElement).value.toUpperCase() });
    this.form.markAsDirty();
  }

  clearAccent(): void {
    this.form.patchValue({ accentColor: '' });
    this.form.markAsDirty();
  }

  /** The placeholders the page zones take, shown in their hint. */
  readonly zonePlaceholderList = ['{{logo}}', '{{page}}', '{{pages}}', '{{document.title}}', '{{document.number}}', '{{document.issueDate}}',
    '{{document.dueDate}}', '{{seller.name}}', '{{seller.siret}}', '{{seller.vatNumber}}'];
  readonly zonePlaceholders = this.zonePlaceholderList.join(' ');

  /** The zone a placeholder goes into: the last one focused, the footer's left one at first. */
  private zone: { name: ZoneControl; input: HTMLInputElement | null } = { name: 'footer', input: null };

  zoneFocused(name: ZoneControl, input: HTMLInputElement): void {
    this.zone = { name, input };
  }

  /** Inserts a placeholder in the last zone focused, where its caret was, then puts the caret after it. */
  insertPlaceholder(placeholder: string): void {
    const control = this.form.get(this.zone.name)!;
    const value: string = control.value ?? '';
    const input = this.zone.input;
    const start = input?.selectionStart ?? value.length;
    const end = input?.selectionEnd ?? value.length;
    const next = (value.slice(0, start) + placeholder + value.slice(end)).slice(0, 200);
    control.setValue(next);
    control.markAsDirty();
    if (input) {
      const caret = Math.min(start + placeholder.length, next.length);
      input.focus();
      input.setSelectionRange(caret, caret);
    }
  }

  /** Moves a block of the body where it was dropped. */
  dropBlock(event: CdkDragDrop<unknown>): void {
    if (event.previousIndex === event.currentIndex) {
      return;
    }
    const blocks = [...this.blocks];
    moveItemInArray(blocks, event.previousIndex, event.currentIndex);
    this.blocks = blocks;
    this.form.markAsDirty();
    this.designChanges.next();
  }

  /** The body's blocks in the order the documents print them, the signature box always listed (printed when {@link signature}). */
  blocks: BodyBlock[] = [...USUAL_BODY_BLOCKS];

  /** Whether the quotes print the box the client signs in. */
  signature = true;

  /** The mentions' and the notes' own styles. */
  blockStyles: Partial<Record<BodyBlock, BlockStyle>> = {};
  readonly styledBlocks = STYLED_BLOCKS;
  readonly blockSizes: BlockStyle['size'][] = ['SMALL', 'NORMAL', 'LARGE'];
  readonly blockAligns: BlockStyle['align'][] = ['LEFT', 'CENTER', 'RIGHT'];
  readonly blockColors: BlockStyle['color'][] = ['TEXT', 'ACCENT', 'GREY'];
  readonly blockFamilies: BlockStyle['family'][] = ['DOCUMENT', 'SANS', 'SERIF'];

  styleOf(block: BodyBlock): BlockStyle {
    return this.blockStyles[block] ?? (block === 'SIGNATURE' ? { ...USUAL_BLOCK_STYLE, align: 'RIGHT' } : USUAL_BLOCK_STYLE);
  }

  /** Changes one part of a block's style. */
  setStyle(block: BodyBlock, change: Partial<BlockStyle>): void {
    this.blockStyles = { ...this.blockStyles, [block]: { ...this.styleOf(block), ...change } };
    this.form.markAsDirty();
    this.designChanges.next();
  }

  /** Moves a block of the body up (-1) or down (1). */
  moveBlock(index: number, delta: number): void {
    const to = index + delta;
    if (to < 0 || to >= this.blocks.length) {
      return;
    }
    const blocks = [...this.blocks];
    [blocks[index], blocks[to]] = [blocks[to], blocks[index]];
    this.blocks = blocks;
    this.form.markAsDirty();
    this.designChanges.next();
  }

  setSignature(shown: boolean): void {
    this.signature = shown;
    this.form.markAsDirty();
    this.designChanges.next();
  }

  /** Whether leaving would lose a change to the identity or to how the documents look, not saved. */
  hasUnsavedChanges(): boolean {
    return this.form.dirty;
  }

  save(): void {
    if (this.form.disabled) {
      return;
    }
    if (this.form.invalid || this.saving || this.accentTooPale || this.quoteAccentTooPale) {
      this.form.markAllAsTouched();
      return;
    }
    const identity = this.formIdentity();
    this.saving = true;
    this.billing.saveIdentity(identity).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: saved => {
        this.show(saved);
        this.saving = false;
        this.userMutated.emit();
        this.notifications.success('profile.billing.saved');
      },
      error: (error: unknown) => {
        this.saving = false;
        if (error instanceof HttpErrorResponse && error.status === 409 && typeof this.notifications.errorWithAction === 'function') {
          this.notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe(() => {
              this.billing.identity().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({ next: refreshed => this.show(refreshed), error: () => undefined });
            });
          return;
        }
        this.notifications.error('profile.billing.saveError');
      }
    });
  }

  /** Draws the pages of an invoice, or of a quote, as the form holds it, before it is saved; drawn again as the form changes. */
  preview(quote = false): void {
    if (this.form.disabled || this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    this.previewing = true;
    this.previewQuote = quote;
    this.previewSub?.unsubscribe();
    const identity = this.formIdentity();
    this.previewSub = this.billing.stylePreview(identity, quote, 1).pipe(switchMap(first => {
      const more = Array.from({ length: Math.min(first.pages, PREVIEW_MAX_PAGES) - 1 }, (_, index) => index + 2);
      return more.length ? forkJoin(more.map(page => this.billing.stylePreview(identity, quote, page)))
        .pipe(map(rest => [first, ...rest])) : of([first]);
    })).subscribe({
      next: (pages: PreviewPage[]) => {
        this.previewing = false;
        if (this.destroyed) {
          return;
        }
        this.revokePreview();
        this.previewPages = pages[0].pages;
        this.previewUrls = pages.map(page => URL.createObjectURL(page.image));
        if (this.previewPending && this.previewQuote !== null && this.form.valid) {
          this.previewPending = false;
          this.preview(this.previewQuote);
        }
      },
      error: () => {
        this.previewing = false;
        this.previewPending = false;
        this.notifications.error('profile.billing.previewError');
      }
    });
  }

  private revokePreview(): void {
    this.previewUrls.forEach(url => URL.revokeObjectURL(url));
    this.previewUrls = [];
  }

  /** The identity the form holds, as saved. */
  private formIdentity(): BillingIdentity {
    return toBillingIdentity(this.form.getRawValue(), {
      company: this.company,
      ownQuoteStyle: this.ownQuoteStyle,
      blocks: this.blocks,
      signature: this.signature,
      blockStyles: this.blockStyles,
      version: this.version
    });
  }

  private show(identity: BillingIdentity): void {
    this.complete = !!identity.complete;
    this.version = identity.version;
    this.ownQuoteStyle = !!(identity.quoteTheme || identity.quoteAccentColor);
    const blocks = identity.bodyBlocks?.length ? identity.bodyBlocks : USUAL_BODY_BLOCKS;
    this.signature = blocks.includes('SIGNATURE');
    this.blocks = this.signature ? [...blocks] : [...blocks, 'SIGNATURE'];
    this.blockStyles = { ...(identity.blockStyles ?? {}) };
    this.assets.syncFromIdentity(identity);
    this.form.reset(identityToFormValues(identity));
  }
}
