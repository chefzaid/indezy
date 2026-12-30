import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, OnDestroy, OnInit, inject, forwardRef } from '@angular/core';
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
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { UNSAVED_PART } from '../../../shared/guards/unsaved-changes.guard';



import { BillingIdentity, BlockStyle, BodyBlock, DeclarationFrequency, VatRegime, LEGAL_FORMS, LegalForm, MICRO_ACTIVITIES, MicroActivity, STYLED_BLOCKS, USUAL_BLOCK_STYLE,
  USUAL_BODY_BLOCKS } from '../../../models';
import { BillingService, PreviewPage } from '../../../services/billing/billing.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { billingId, compactId } from '../../../shared/utils/billing-validators';
import { fieldError } from '../../../shared/utils/form-errors';
import { HelpLinkComponent } from '../../help/help-link.component';
import { saveBlob } from '../../../shared/utils/download-file';
import { countKey } from '../../../shared/utils/count-key';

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
  imports: [DragDropModule, HelpLinkComponent, ReactiveFormsModule, MatButtonModule, MatCardModule, MatFormFieldModule, MatIconModule, MatInputModule, MatCheckboxModule, MatSelectModule,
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
  private readonly confirm = inject(ConfirmDialogService);
  private readonly translate = inject(TranslateService);
  private readonly destroyRef = inject(DestroyRef);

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

  /** The logo shown, as an object URL; null for none. */
  logoUrl: string | null = null;
  logoId: number | null = null;
  uploadingLogo = false;
  termsFileId: number | null = null;
  /** The uploaded font's family; null for none. */
  fontFamily: string | null = null;
  uploadingFont = false;
  letterheadId: number | null = null;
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
  private logoSub?: Subscription;
  private previewSub?: Subscription;
  private destroyed = false;
  uploadingTermsFile = false;
  uploadingLetterhead = false;
  removingFile = false;
  readonly themes = ['SIMPLE', 'MODERN', 'CLASSIC'] as const;

  ngOnDestroy(): void {
    this.destroyed = true;
    this.previewRefresh?.unsubscribe();
    this.logoSub?.unsubscribe();
    this.previewSub?.unsubscribe();
    this.revokeLogo();
    this.revokePreview();
  }

  uploadLogo(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (!file) {
      return;
    }
    if (file.size > 2 * 1024 * 1024 || !/^image\/(png|jpeg)$/.test(file.type)) {
      this.notifications.error('profile.billing.logoRefused');
      return;
    }
    this.uploadingLogo = true;
    this.billing.uploadLogo(file).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: identity => {
        this.uploadingLogo = false;
        this.showLogo(identity.logoId ?? null);
        this.version = identity.version;
        this.notifications.success('profile.billing.logoSaved');
      },
      error: () => {
        this.uploadingLogo = false;
        this.notifications.error('profile.billing.logoRefused');
      }
    });
  }

  uploadTermsFile(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (!file || this.uploadingTermsFile) {
      return;
    }
    if (file.size > 5 * 1024 * 1024 || file.type !== 'application/pdf') {
      this.notifications.error('profile.billing.termsFileRefused');
      return;
    }
    this.uploadingTermsFile = true;
    this.billing.uploadTermsFile(file).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: identity => {
        this.uploadingTermsFile = false;
        this.termsFileId = identity.quoteTermsFileId ?? null;
        this.version = identity.version;
        this.notifications.success('profile.billing.termsFileSaved');
      },
      error: () => {
        this.uploadingTermsFile = false;
        this.notifications.error('profile.billing.termsFileRefused');
      }
    });
  }

  uploadLetterhead(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (!file || this.uploadingLetterhead) {
      return;
    }
    if (file.size > 5 * 1024 * 1024 || file.type !== 'application/pdf') {
      this.notifications.error('profile.billing.letterheadRefused');
      return;
    }
    this.uploadingLetterhead = true;
    this.billing.uploadLetterhead(file).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: identity => {
        this.uploadingLetterhead = false;
        this.letterheadId = identity.letterheadId ?? null;
        this.version = identity.version;
        this.notifications.success('profile.billing.letterheadSaved');
      },
      error: (error: HttpErrorResponse) => {
        this.uploadingLetterhead = false;
        const reason = error.status === 400 ? (error.error as { message?: string } | null)?.message ?? '' : '';
        this.notifications.error(/A4/.test(reason) ? 'profile.billing.letterheadSize' : /embed/.test(reason) ? 'profile.billing.letterheadFonts' :
          /one or two/.test(reason) ? 'profile.billing.letterheadPages' : 'profile.billing.letterheadRefused');
      }
    });
  }

  openLetterhead(): void {
    if (this.letterheadId === null) {
      return;
    }
    this.billing.letterhead(this.letterheadId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => saveBlob(blob, 'papier-en-tete.pdf'),
      error: () => this.notifications.error('profile.billing.loadError')
    });
  }

  removeLetterhead(): void {
    if (this.removingFile) {
      return;
    }
    this.removeConfirmed(() => {
      this.removingFile = true;
      this.billing.removeLetterhead().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: identity => {
          this.removingFile = false;
          this.letterheadId = null;
          this.version = identity?.version;
        },
        error: () => {
          this.removingFile = false;
          this.notifications.error('common.deleteError');
        }
      });
    });
  }

  removeTermsFile(): void {
    if (this.removingFile) {
      return;
    }
    this.removeConfirmed(() => {
      this.removingFile = true;
      this.billing.removeTermsFile().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: identity => {
          this.removingFile = false;
          this.termsFileId = null;
          this.version = identity?.version;
        },
        error: () => {
          this.removingFile = false;
          this.notifications.error('common.deleteError');
        }
      });
    });
  }

  openTermsFile(): void {
    if (this.termsFileId === null) {
      return;
    }
    this.billing.termsFile(this.termsFileId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => saveBlob(blob, 'cgv.pdf'),
      error: () => this.notifications.error('profile.billing.loadError')
    });
  }

  /** Uploads the font chosen: one TrueType file, or two when the bold face comes with it (the one named bold). */
  uploadFont(event: Event): void {
    const input = event.target as HTMLInputElement;
    const files = [...(input.files ?? [])];
    input.value = '';
    if (!files.length) {
      return;
    }
    if (files.length > 2 || files.some(file => file.size > 5 * 1024 * 1024 || !/\.(ttf|otf)$/i.test(file.name))) {
      this.notifications.error('profile.billing.fontRefused');
      return;
    }
    const bold = files.length === 2 ? files.find(file => /bold|gras/i.test(file.name)) ?? files[1] : null;
    const regular = files.find(file => file !== bold) ?? files[0];
    this.uploadingFont = true;
    this.billing.uploadFont(regular, bold).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: identity => {
        this.uploadingFont = false;
        this.fontFamily = identity.fontFamily ?? null;
        this.letterheadId = identity.letterheadId ?? null;
        this.version = identity.version;
        this.form.patchValue({ font: identity.font ?? 'CUSTOM' });
        this.notifications.success('profile.billing.fontSaved', undefined, { family: this.fontFamily });
      },
      error: (error: HttpErrorResponse) => {
        this.uploadingFont = false;
        const reason = error.status === 400 ? (error.error as { message?: string } | null)?.message ?? '' : '';
        this.notifications.error(/licen[cs]e/i.test(reason) ? 'profile.billing.fontLicence' : /CFF/.test(reason) ? 'profile.billing.fontCff' :
          /lacks letters/.test(reason) ? 'profile.billing.fontLetters' : 'profile.billing.fontRefused');
      }
    });
  }

  removeFont(): void {
    if (this.removingFile) {
      return;
    }
    this.removeConfirmed(() => {
      this.removingFile = true;
      this.billing.removeFont().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: identity => {
          this.removingFile = false;
          this.fontFamily = null;
          this.version = identity?.version;
          this.form.patchValue({ font: identity.font ?? 'SANS' });
        },
        error: () => {
          this.removingFile = false;
          this.notifications.error('common.deleteError');
        }
      });
    });
  }

  /** Removes an uploaded file once confirmed: it is deleted, to upload again to use it. */
  private removeConfirmed(remove: () => void): void {
    this.confirm.confirm({ messageKey: 'profile.billing.removeFileConfirm', confirmKey: 'profile.billing.logoRemove', danger: true })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(confirmed => {
        if (confirmed) {
          remove();
        }
      });
  }

  removeLogo(): void {
    if (this.removingFile) {
      return;
    }
    this.removeConfirmed(() => {
      this.removingFile = true;
      this.billing.removeLogo().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: identity => {
          this.removingFile = false;
          this.version = identity?.version;
          this.showLogo(null);
        },
        error: () => {
          this.removingFile = false;
          this.notifications.error('common.deleteError');
        }
      });
    });
  }

  private showLogo(id: number | null): void {
    if (id === this.logoId) {
      return;
    }
    this.logoId = id;
    this.logoSub?.unsubscribe();
    this.revokeLogo();
    if (id !== null) {
      this.logoSub = this.billing.logo(id).subscribe({
        next: blob => {
          if (this.destroyed) {
            return;
          }
          this.revokeLogo();
          this.logoUrl = URL.createObjectURL(blob);
        },
        error: () => undefined
      });
    }
  }

  private revokeLogo(): void {
    if (this.logoUrl) {
      URL.revokeObjectURL(this.logoUrl);
      this.logoUrl = null;
    }
  }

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
    if (this.form.invalid) {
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
    const value = this.form.getRawValue();
    return {
      legalName: value.legalName?.trim() || null,
      legalForm: value.legalForm,
      siret: compactId(value.siret) || null,
      vatExempt: !!value.vatExempt,
      vatNumber: compactId(value.vatNumber, true) || null,
      vatRate: value.vatRate,
      shareCapital: this.company ? value.shareCapital : null,
      registration: this.company ? value.registration?.trim() || null : null,
      address: value.address?.trim() || null,
      iban: compactId(value.iban, true) || null,
      bic: compactId(value.bic, true) || null,
      paymentTermDays: value.paymentTermDays,
      invoicePrefix: value.invoicePrefix?.trim() || null,
      latePaymentRate: value.latePaymentRate ?? null,
      microActivity: value.microActivity ?? 'BNC_SSI',
      incomeTaxDischarge: !!value.incomeTaxDischarge,
      declarationFrequency: value.declarationFrequency ?? 'MONTHLY',
      ownContributionRate: value.ownContributionRate ?? null,
      managerPay: value.managerPay ?? null,
      managerDividends: value.managerDividends ?? null,
      accidentRate: value.accidentRate ?? null,
      incomeTaxFrequency: value.incomeTaxFrequency ?? 'MONTHLY',
      vatRegime: value.vatRegime ?? 'SIMPLIFIED',
      quoteTerms: value.quoteTerms?.trim() || null,
      accentColor: value.accentColor || null,
      header: value.header?.trim() || null,
      font: value.font ?? 'SANS',
      theme: value.theme ?? 'SIMPLE',
      letterheadTop: value.letterheadTop ?? null,
      letterheadBottom: value.letterheadBottom ?? null,
      quoteTheme: this.ownQuoteStyle ? value.quoteTheme ?? null : null,
      quoteAccentColor: this.ownQuoteStyle ? value.quoteAccentColor || null : null,
      bodyBlocks: this.blocks.filter(block => block !== 'SIGNATURE' || this.signature),
      blockStyles: this.blockStyles,
      footer: value.footer?.trim() || null,
      footerCenter: value.footerCenter?.trim() || null,
      footerRight: value.footerRight?.trim() || null,
      pageHeaderLeft: value.pageHeaderLeft?.trim() || null,
      pageHeaderRight: value.pageHeaderRight?.trim() || null,
      logoPlacement: value.logoPlacement ?? 'LEFT',
      logoSize: value.logoSize ?? 'MEDIUM',
      invoiceNotes: value.invoiceNotes?.trim() || null,
      quoteNotes: value.quoteNotes?.trim() || null,
      ...(this.version !== undefined ? { version: this.version } : {})
    };
  }

  private show(identity: BillingIdentity): void {
    this.complete = !!identity.complete;
    this.version = identity.version;
    this.termsFileId = identity.quoteTermsFileId ?? null;
    this.fontFamily = identity.fontFamily ?? null;
    this.letterheadId = identity.letterheadId ?? null;
    this.ownQuoteStyle = !!(identity.quoteTheme || identity.quoteAccentColor);
    const blocks = identity.bodyBlocks?.length ? identity.bodyBlocks : USUAL_BODY_BLOCKS;
    this.signature = blocks.includes('SIGNATURE');
    this.blocks = this.signature ? [...blocks] : [...blocks, 'SIGNATURE'];
    this.blockStyles = { ...(identity.blockStyles ?? {}) };
    this.showLogo(identity.logoId ?? null);
    this.form.reset({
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
    });
  }
}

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
