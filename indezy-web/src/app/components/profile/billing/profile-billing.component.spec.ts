import { HttpErrorResponse } from '@angular/common/http';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { ComponentFixture, TestBed, discardPeriodicTasks, fakeAsync, tick } from '@angular/core/testing';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { UNSAVED_PART } from '../../../shared/guards/unsaved-changes.guard';

import { BillingIdentity } from '../../../models';
import { BillingService } from '../../../services/billing/billing.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { PREVIEW_DELAY_MS, ProfileBillingComponent, contrastOnWhite } from './profile-billing.component';
import en from '../../../../assets/i18n/en.json';

describe('ProfileBillingComponent', () => {
  // Each removal is confirmed; a test answers no where it says so.
  let confirmDialog: jasmine.SpyObj<ConfirmDialogService>;
  let billing: jasmine.SpyObj<BillingService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  const defaults: BillingIdentity = { legalName: 'Alice Martin', legalForm: null, siret: null, vatNumber: null, vatExempt: true,
    vatRate: 20, shareCapital: null, registration: null, address: '18 rue du Sentier\nParis', iban: null, bic: null, paymentTermDays: 30,
    invoicePrefix: 'F', complete: false };

  function create(read = of(defaults)): ComponentFixture<ProfileBillingComponent> {
    billing.identity.and.returnValue(read);
    confirmDialog = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    confirmDialog.confirm.and.returnValue(of(true));
    TestBed.configureTestingModule({
      imports: [ProfileBillingComponent, TranslateModule.forRoot()],
      providers: [{ provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: BillingService, useValue: billing }, { provide: NotificationService, useValue: notifications }, { provide: ConfirmDialogService, useValue: confirmDialog }]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('en', en);
    translate.use('en');
    const fixture = TestBed.createComponent(ProfileBillingComponent);
    fixture.detectChanges();
    return fixture;
  }

  function text(fixture: ComponentFixture<ProfileBillingComponent>): string {
    fixture.detectChanges();
    return (fixture.nativeElement as HTMLElement).textContent ?? '';
  }

  beforeEach(() => {
    billing = jasmine.createSpyObj('BillingService', ['identity', 'saveIdentity', 'uploadLogo', 'removeLogo', 'logo', 'uploadTermsFile', 'removeTermsFile', 'termsFile',
      'uploadFont', 'removeFont', 'uploadLetterhead', 'removeLetterhead', 'letterhead', 'stylePreview']);
    billing.logo.and.returnValue(of(new Blob(['png'], { type: 'image/png' })));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error', 'errorWithAction']);
  });

  it('shows the identity and what it lacks to issue invoices', () => {
    const fixture = create();
    expect(fixture.componentInstance.form.value.legalName).toBe('Alice Martin');
    expect(text(fixture)).toContain('Fill in the SIRET');
    expect((fixture.nativeElement as HTMLElement).querySelector('input[formControlName="vatNumber"]')).toBeNull();
  });

  it('asks a company for its capital and registration, a VAT payer for its number, and tells portage apart', () => {
    const fixture = create();
    const form = fixture.componentInstance.form;
    form.patchValue({ legalForm: 'SASU', vatExempt: false });
    expect(text(fixture)).toContain('Share capital');
    expect(text(fixture)).toContain('VAT number');
    form.patchValue({ legalForm: 'PORTAGE' });
    expect(text(fixture)).toContain('the portage company invoices your clients');
  });

  it('saves the identity compacted, keeping a company\'s fields only for a company', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    billing.saveIdentity.and.returnValue(of({ ...defaults, siret: '55210055400012', complete: true }));
    component.form.patchValue({ legalForm: 'MICRO_ENTREPRISE', siret: '552 100 554 00012', iban: 'fr76 3000 6000 0112 3456 7890 189',
      bic: 'bnpafrpp', shareCapital: 1000, registration: 'RCS Paris', latePaymentRate: 12.15, quoteTerms: '  Article 1  ', footer: ' alice.dev ', quoteNotes: ' Sur devis. ', header: ' Architecte Java ' });
    component.form.markAsDirty();
    expect(component.hasUnsavedChanges()).toBeTrue();

    component.save();
    expect(component.hasUnsavedChanges()).toBeFalse();

    expect(billing.saveIdentity).toHaveBeenCalledWith(jasmine.objectContaining({ siret: '55210055400012', iban: 'FR7630006000011234567890189',
      bic: 'BNPAFRPP', shareCapital: null, registration: null, vatExempt: true, latePaymentRate: 12.15, quoteTerms: 'Article 1', footer: 'alice.dev', quoteNotes: 'Sur devis.', invoiceNotes: null, logoPlacement: 'LEFT', logoSize: 'MEDIUM', header: 'Architecte Java', font: 'SANS' }));
    expect(component.complete).toBeTrue();
    expect(notifications.success).toHaveBeenCalledWith('profile.billing.saved');

    component.form.patchValue({ legalForm: 'SAS', shareCapital: 1000, registration: ' RCS Paris 552 100 554 ', vatNumber: '', bic: '',
      legalName: ' ', address: '', invoicePrefix: '' });
    component.save();
    expect(billing.saveIdentity).toHaveBeenCalledWith(jasmine.objectContaining({ shareCapital: 1000, registration: 'RCS Paris 552 100 554',
      vatNumber: null, bic: null, legalName: null, address: null, invoicePrefix: null }));
    // A rate beyond 100 % is refused before it is sent.
    component.form.patchValue({ latePaymentRate: 150 });
    expect(component.form.controls.latePaymentRate.invalid).toBeTrue();
  });

  it('asks a micro-entrepreneur for the activity, the declarations and the versement libératoire, and saves them', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    billing.saveIdentity.and.returnValue(of({ ...defaults }));
    component.form.patchValue({ legalForm: 'SASU' });
    fixture.detectChanges();
    const element = fixture.nativeElement as HTMLElement;
    expect(element.querySelector('[data-billing-micro-activity]')).toBeNull();
    // An EI: its activity (SSI or CIPAV) only, no declaration frequency nor versement libératoire.
    component.form.patchValue({ legalForm: 'EI' });
    fixture.detectChanges();
    expect(element.querySelector('[data-billing-micro-activity]')).not.toBeNull();
    expect(element.querySelector('[data-billing-declaration-frequency]')).toBeNull();
    expect(element.querySelector('[data-billing-income-tax-discharge]')).toBeNull();
    expect(element.querySelector('[data-billing-manager-pay]')).toBeNull();
    // An EURL: the manager's pay and dividends, saved.
    component.form.patchValue({ legalForm: 'EURL', managerPay: 42000, managerDividends: 3000 });
    fixture.detectChanges();
    expect(element.querySelector('[data-billing-manager-pay]')).not.toBeNull();
    expect(element.querySelector('[data-billing-manager-dividends]')).not.toBeNull();
    component.form.patchValue({ managerPay: -1 });
    expect(component.form.controls.managerPay.invalid).toBeTrue();
    // A SASU: the president's gross pay and the accident-at-work rate, no dividends.
    component.form.patchValue({ legalForm: 'SASU', managerPay: 42000 });
    fixture.detectChanges();
    expect(element.querySelector('[data-billing-accident-rate]')).not.toBeNull();
    expect(element.querySelector('[data-billing-manager-dividends]')).toBeNull();
    component.form.patchValue({ accidentRate: 25 });
    expect(component.form.controls.accidentRate.invalid).toBeTrue();
    component.form.patchValue({ accidentRate: 0.8, managerPay: 42000, legalForm: 'MICRO_ENTREPRISE' });
    expect(element.querySelector('[data-billing-own-rate]')).not.toBeNull();
    component.form.patchValue({ legalForm: 'MICRO_ENTREPRISE', microActivity: 'BIC_SERVICES', declarationFrequency: 'QUARTERLY',
      incomeTaxDischarge: true });
    fixture.detectChanges();
    expect(element.querySelector('[data-billing-micro-activity]')).not.toBeNull();
    component.save();
    expect(billing.saveIdentity).toHaveBeenCalledWith(jasmine.objectContaining({ microActivity: 'BIC_SERVICES', declarationFrequency: 'QUARTERLY',
      incomeTaxDischarge: true, ownContributionRate: null }));
    // Paid with the contributions: no income-tax instalments to set; without it, their frequency.
    expect(element.querySelector('[data-billing-income-tax-frequency]')).toBeNull();
    component.form.patchValue({ legalForm: 'MICRO_ENTREPRISE', incomeTaxDischarge: false, incomeTaxFrequency: 'QUARTERLY' });
    fixture.detectChanges();
    expect(element.querySelector('[data-billing-income-tax-frequency]')).not.toBeNull();
    component.save();
    expect(billing.saveIdentity).toHaveBeenCalledWith(jasmine.objectContaining({ incomeTaxFrequency: 'QUARTERLY' }));
    component.form.patchValue({ ownContributionRate: 120 });
    expect(component.form.controls.ownContributionRate.invalid).toBeTrue();
  });

  it('asks how the VAT is declared only when it is charged, and saves it', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    billing.saveIdentity.and.returnValue(of({ ...defaults }));
    const element = fixture.nativeElement as HTMLElement;
    component.form.patchValue({ vatExempt: true });
    fixture.detectChanges();
    expect(element.querySelector('[data-billing-vat-regime]')).toBeNull();
    component.form.patchValue({ vatExempt: false, vatNumber: 'FR40303265045', vatRegime: 'NORMAL_QUARTERLY' });
    fixture.detectChanges();
    expect(element.querySelector('[data-billing-vat-regime]')).not.toBeNull();
    component.save();
    expect(billing.saveIdentity).toHaveBeenCalledWith(jasmine.objectContaining({ vatRegime: 'NORMAL_QUARTERLY' }));
  });

  it('refuses a malformed IBAN, and says when it cannot save or read', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.form.patchValue({ iban: 'FR7630006000011234567890188' });
    component.save();
    expect(billing.saveIdentity).not.toHaveBeenCalled();
    expect(component.error('iban')).toBe('This IBAN is not valid');

    component.form.patchValue({ iban: '' });
    billing.saveIdentity.and.returnValue(throwError(() => new Error('500')));
    component.save();
    expect(component.saving).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('profile.billing.saveError');

    TestBed.resetTestingModule();
    billing.saveIdentity.calls.reset();
    const unread = create(throwError(() => new Error('500')));
    expect(notifications.error).toHaveBeenCalledWith('profile.billing.loadError');
    // Saved from the empty form, the identity would be cleared: the form stays locked.
    expect(unread.componentInstance.form.disabled).toBeTrue();
    expect(unread.nativeElement.querySelector('[data-billing-unread]')).not.toBeNull();
    expect((unread.nativeElement.querySelector('[data-billing-save]') as HTMLButtonElement).disabled).toBeTrue();
    unread.componentInstance.save();
    expect(billing.saveIdentity).not.toHaveBeenCalled();
  });

  it('orders the body\'s blocks and leaves out the quotes\' signature box', () => {
    const fixture = create(of({ ...defaults, bodyBlocks: ['LINES', 'NOTES', 'MENTIONS'] }));
    const component = fixture.componentInstance;
    expect(component.blocks).toEqual(['LINES', 'NOTES', 'MENTIONS', 'SIGNATURE']);
    expect(component.signature).toBeFalse();
    const element = fixture.nativeElement as HTMLElement;
    expect(element.querySelector('[data-body-block-up="LINES"]')!.hasAttribute('disabled')).toBeTrue();
    expect(element.querySelector('[data-body-block-down="NOTES"]')!.getAttribute('aria-label')).toBe('Move Notes down');
    (element.querySelector('[data-body-block-down="NOTES"]') as HTMLButtonElement).click();
    expect(component.blocks).toEqual(['LINES', 'MENTIONS', 'NOTES', 'SIGNATURE']);
    component.moveBlock(3, 1);
    expect(component.blocks).toEqual(['LINES', 'MENTIONS', 'NOTES', 'SIGNATURE']);
    component.moveBlock(3, -1);
    component.setSignature(true);
    expect(component.form.dirty).toBeTrue();
    billing.saveIdentity.and.returnValue(of({ ...defaults, bodyBlocks: ['LINES', 'MENTIONS', 'SIGNATURE', 'NOTES'] }));
    component.save();
    expect(billing.saveIdentity).toHaveBeenCalledWith(jasmine.objectContaining({ bodyBlocks: ['LINES', 'MENTIONS', 'SIGNATURE', 'NOTES'] }));
    component.setSignature(false);
    component.save();
    expect(billing.saveIdentity).toHaveBeenCalledWith(jasmine.objectContaining({ bodyBlocks: ['LINES', 'MENTIONS', 'NOTES'] }));
  });

  it('saves the page zones trimmed, an empty one as none, and lists the placeholders they take', () => {
    const fixture = create(of({ ...defaults, footerRight: 'Page {{page}}/{{pages}}' }));
    const component = fixture.componentInstance;
    expect(component.form.value.footerRight).toBe('Page {{page}}/{{pages}}');
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-billing-page-zones] .hint')!.textContent).toContain('{{seller.siret}}');
    component.form.patchValue({ footerCenter: ' SIRET {{seller.siret}} ', pageHeaderRight: '{{document.title}} {{document.number}}', footerRight: ' ' });
    billing.saveIdentity.and.returnValue(of(defaults));
    component.save();
    expect(billing.saveIdentity).toHaveBeenCalledWith(jasmine.objectContaining({ footerCenter: 'SIRET {{seller.siret}}', footerRight: null,
      pageHeaderLeft: null, pageHeaderRight: '{{document.title}} {{document.number}}' }));
  });

  it('styles the mentions and the notes, the other blocks taking none', () => {
    const fixture = create(of({ ...defaults, blockStyles: { NOTES: { size: 'LARGE', align: 'CENTER', framed: true, shaded: false, color: 'TEXT', bold: false, family: 'DOCUMENT' } } }));
    const component = fixture.componentInstance;
    expect(component.styleOf('NOTES').align).toBe('CENTER');
    expect(component.styleOf('MENTIONS')).toEqual({ size: 'SMALL', align: 'LEFT', framed: false, shaded: false, color: 'TEXT', bold: false,
      family: 'DOCUMENT' });
    const element = fixture.nativeElement as HTMLElement;
    expect(element.querySelector('[data-body-block-style="NOTES"]')).not.toBeNull();
    expect(element.querySelector('[data-body-block-style="LINES"] [data-lines-shaded-rows]')).not.toBeNull();
    expect(element.querySelector('[data-body-block-style="SIGNATURE"] [data-signature-side]')).not.toBeNull();
    expect(component.styleOf('SIGNATURE').align).toBe('RIGHT');
    component.setStyle('MENTIONS', { shaded: true, color: 'ACCENT', bold: true, family: 'SERIF' });
    expect(component.form.dirty).toBeTrue();
    billing.saveIdentity.and.returnValue(of(defaults));
    component.save();
    expect(billing.saveIdentity).toHaveBeenCalledWith(jasmine.objectContaining({ blockStyles: {
      NOTES: { size: 'LARGE', align: 'CENTER', framed: true, shaded: false, color: 'TEXT', bold: false, family: 'DOCUMENT' },
      MENTIONS: { size: 'SMALL', align: 'LEFT', framed: false, shaded: true, color: 'ACCENT', bold: true, family: 'SERIF' } } }));
  });

  it('moves a dropped block and inserts a placeholder where the caret was in the last zone focused', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.dropBlock({ previousIndex: 2, currentIndex: 0 } as never);
    expect(component.blocks).toEqual(['NOTES', 'LINES', 'MENTIONS', 'SIGNATURE']);
    expect(component.form.dirty).toBeTrue();
    component.dropBlock({ previousIndex: 1, currentIndex: 1 } as never);
    expect(component.blocks).toEqual(['NOTES', 'LINES', 'MENTIONS', 'SIGNATURE']);

    // Without a zone focused, the footer's left one, at its end.
    component.form.patchValue({ footer: 'alice.dev' });
    component.insertPlaceholder('{{page}}');
    expect(component.form.value.footer).toBe('alice.dev{{page}}');
    const element = fixture.nativeElement as HTMLElement;
    const right = element.querySelector('[data-billing-footer-right]') as HTMLInputElement;
    component.form.patchValue({ footerRight: 'Page  of ' });
    right.dispatchEvent(new Event('focus'));
    right.setSelectionRange(5, 5);
    (element.querySelector('[data-billing-zone-insert="{{page}}"]') as HTMLButtonElement).click();
    expect(component.form.value.footerRight).toBe('Page {{page}} of ');
    expect(right.selectionStart).toBe(13);
    right.setSelectionRange(17, 17);
    component.insertPlaceholder('{{pages}}');
    expect(component.form.value.footerRight).toBe('Page {{page}} of {{pages}}');
  });

  it('takes an accent colour dark enough to read, refusing a pale one', () => {
    const component = create().componentInstance;
    component.setAccent({ target: { value: '#ffee88' } } as unknown as Event);
    expect(component.accentTooPale).toBeTrue();
    component.save();
    expect(billing.saveIdentity).not.toHaveBeenCalled();
    component.setAccent({ target: { value: '#1f4e79' } } as unknown as Event);
    expect(component.form.value.accentColor).toBe('#1F4E79');
    expect(component.accentTooPale).toBeFalse();
    component.clearAccent();
    expect(component.form.value.accentColor).toBe('');
    expect(contrastOnWhite('#000000')).toBeCloseTo(21, 0);
  });

  it('shows, replaces and removes the documents\' logo', () => {
    const fixture = create(of({ ...defaults, logoId: 3 }));
    expect(billing.logo).toHaveBeenCalledWith(3);
    const component = fixture.componentInstance;
    billing.logo.and.returnValue(of(new Blob(['png'], { type: 'image/png' })));
    billing.uploadLogo.and.returnValue(of({ ...defaults, logoId: 4 }));
    const input = document.createElement('input');
    input.type = 'file';
    const files = new DataTransfer();
    files.items.add(new File(['png'], 'logo.png', { type: 'image/png' }));
    input.files = files.files;
    component.uploadLogo({ target: input } as unknown as Event);
    expect(billing.uploadLogo).toHaveBeenCalled();
    expect(component.logoId).toBe(4);
    expect(component.logoUrl).toContain('blob:');
    expect(notifications.success).toHaveBeenCalledWith('profile.billing.logoSaved');

    const gif = new DataTransfer();
    gif.items.add(new File(['gif'], 'logo.gif', { type: 'image/gif' }));
    input.files = gif.files;
    component.uploadLogo({ target: input } as unknown as Event);
    expect(notifications.error).toHaveBeenCalledWith('profile.billing.logoRefused');
    expect(billing.uploadLogo).toHaveBeenCalledTimes(1);

    billing.removeLogo.and.returnValue(of({ ...defaults, logoId: null }));
    component.removeLogo();
    expect(component.logoId).toBeNull();
    expect(component.logoUrl).toBeNull();
    fixture.destroy();
  });

  it('appends a terms and conditions PDF to the quotes, opens and removes it', () => {
    const component = create().componentInstance;
    billing.uploadTermsFile.and.returnValue(of({ ...defaults, quoteTermsFileId: 7 }));
    const input = document.createElement('input');
    input.type = 'file';
    const files = new DataTransfer();
    files.items.add(new File(['%PDF'], 'cgv.pdf', { type: 'application/pdf' }));
    input.files = files.files;
    component.uploadTermsFile({ target: input } as unknown as Event);
    expect(component.termsFileId).toBe(7);
    expect(notifications.success).toHaveBeenCalledWith('profile.billing.termsFileSaved');
    const click = spyOn(HTMLAnchorElement.prototype, 'click');
    billing.termsFile.and.returnValue(of(new Blob(['%PDF'])));
    component.openTermsFile();
    expect(billing.termsFile).toHaveBeenCalledWith(7);
    expect(click).toHaveBeenCalled();
    const png = new DataTransfer();
    png.items.add(new File(['png'], 'cgv.png', { type: 'image/png' }));
    input.files = png.files;
    component.uploadTermsFile({ target: input } as unknown as Event);
    expect(notifications.error).toHaveBeenCalledWith('profile.billing.termsFileRefused');
    billing.removeTermsFile.and.returnValue(of({ ...defaults, quoteTermsFileId: null }));
    component.removeTermsFile();
    expect(component.termsFileId).toBeNull();
  });

  it('uploads a font with its bold face, says why one is refused, and goes back to a bundled one', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const input = document.createElement('input');
    input.type = 'file';
    const pick = (...names: string[]): void => {
      const files = new DataTransfer();
      names.forEach(name => files.items.add(new File(['ttf'], name)));
      input.files = files.files;
      component.uploadFont({ target: input } as unknown as Event);
    };
    billing.uploadFont.and.returnValue(of({ ...defaults, font: 'CUSTOM', fontFileId: 7, fontFamily: 'Ma Police' }));
    pick('MaPolice-Bold.ttf', 'MaPolice-Regular.ttf');
    const [regular, bold] = billing.uploadFont.calls.mostRecent().args;
    expect(regular.name).toBe('MaPolice-Regular.ttf');
    expect(bold?.name).toBe('MaPolice-Bold.ttf');
    expect(component.fontFamily).toBe('Ma Police');
    expect(component.form.value.font).toBe('CUSTOM');
    expect(notifications.success).toHaveBeenCalledWith('profile.billing.fontSaved', undefined, { family: 'Ma Police' });
    expect(text(fixture)).toContain('Replace my font');

    pick('police.woff');
    expect(notifications.error).toHaveBeenCalledWith('profile.billing.fontRefused');
    const refusal = (message: string): void => {
      billing.uploadFont.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400, error: { message } })));
      pick('Police.ttf');
    };
    refusal('This font\'s licence does not allow embedding it in a document');
    expect(notifications.error).toHaveBeenCalledWith('profile.billing.fontLicence');
    refusal('This OpenType font draws its letters with CFF outlines');
    expect(notifications.error).toHaveBeenCalledWith('profile.billing.fontCff');
    refusal('This font lacks letters an invoice prints: €');
    expect(notifications.error).toHaveBeenCalledWith('profile.billing.fontLetters');
    expect(billing.uploadFont.calls.mostRecent().args[1]).toBeNull();

    billing.removeFont.and.returnValue(of({ ...defaults, font: 'SANS' }));
    component.removeFont();
    expect(component.fontFamily).toBeNull();
    expect(component.form.value.font).toBe('SANS');
    billing.removeFont.and.returnValue(throwError(() => new Error('down')));
    component.removeFont();
    expect(notifications.error).toHaveBeenCalledWith('common.deleteError');
  });

  it('draws the documents over a letterhead, says why one is refused, opens and removes it', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const input = document.createElement('input');
    input.type = 'file';
    const pick = (name: string, type: string): void => {
      const files = new DataTransfer();
      files.items.add(new File(['%PDF'], name, { type }));
      input.files = files.files;
      component.uploadLetterhead({ target: input } as unknown as Event);
    };
    billing.uploadLetterhead.and.returnValue(of({ ...defaults, letterheadId: 6 }));
    pick('papier.pdf', 'application/pdf');
    expect(component.letterheadId).toBe(6);
    expect(notifications.success).toHaveBeenCalledWith('profile.billing.letterheadSaved');
    expect(text(fixture)).toContain('Replace the letterhead');
    // The room its header and footer take, sent with the form and read back.
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-billing-letterhead-margins]')).not.toBeNull();
    component.form.patchValue({ letterheadTop: 45, letterheadBottom: 20 });
    billing.stylePreview.and.returnValue(of({ image: new Blob(['png']), pages: 1 }));
    component.preview();
    expect(billing.stylePreview).toHaveBeenCalledWith(jasmine.objectContaining({ letterheadTop: 45, letterheadBottom: 20 }), false, 1);

    pick('papier.png', 'image/png');
    expect(notifications.error).toHaveBeenCalledWith('profile.billing.letterheadRefused');
    for (const [message, key] of [['A letterhead is an upright A4 page', 'letterheadSize'], ['uses fonts it does not embed', 'letterheadFonts'],
      ['A letterhead has one or two pages', 'letterheadPages'], ['other', 'letterheadRefused']]) {
      billing.uploadLetterhead.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400, error: { message } })));
      pick('papier.pdf', 'application/pdf');
      expect(notifications.error).toHaveBeenCalledWith(`profile.billing.${key}`);
    }

    const link = jasmine.createSpyObj('a', ['click']);
    spyOn(document, 'createElement').and.callFake(() => link as never);
    billing.letterhead.and.returnValue(of(new Blob(['%PDF'])));
    component.openLetterhead();
    expect(billing.letterhead).toHaveBeenCalledWith(6);
    billing.removeLetterhead.and.returnValue(of({ ...defaults, letterheadId: null }));
    component.removeLetterhead();
    expect(component.letterheadId).toBeNull();
    component.openLetterhead();
    expect(billing.letterhead).toHaveBeenCalledTimes(1);
  });

  it('draws every page of the preview, then draws it again shortly after a change', fakeAsync(() => {
    const fixture = create();
    const component = fixture.componentInstance;
    billing.stylePreview.and.callFake((_identity: unknown, _quote: boolean, page: number) =>
      of({ image: new Blob(['page ' + page], { type: 'image/png' }), pages: 2 }));
    component.preview(true);
    expect(billing.stylePreview.calls.allArgs().map(args => args[2])).toEqual([1, 2]);
    expect(component.previewUrls.length).toBe(2);
    expect(component.previewPages).toBe(2);
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelectorAll('[data-billing-preview] img').length).toBe(2);
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-billing-preview-page="2"]')!.getAttribute('alt'))
      .toBe('Page 2 of 2 of the preview');

    const firstPage = (fixture.nativeElement as HTMLElement).querySelector('[data-billing-preview-page="1"]') as HTMLImageElement;
    const firstSource = firstPage.src;

    // A change to the form or to the blocks draws the quote again once things settle.
    component.form.patchValue({ footer: 'alice.dev' });
    component.setStyle('NOTES', { bold: true });
    tick(PREVIEW_DELAY_MS - 1);
    expect(billing.stylePreview).toHaveBeenCalledTimes(2);
    tick(1);
    expect(billing.stylePreview).toHaveBeenCalledTimes(4);
    expect(billing.stylePreview).toHaveBeenCalledWith(jasmine.objectContaining({ footer: 'alice.dev' }), true, 1);
    // Drawn again, the pages keep their images, the new drawing replacing the old one in place (no page rebuilt, no jump).
    fixture.detectChanges();
    const redrawn = (fixture.nativeElement as HTMLElement).querySelector('[data-billing-preview-page="1"]') as HTMLImageElement;
    expect(redrawn).toBe(firstPage);
    expect(redrawn.src).not.toBe(firstSource);
    fixture.destroy();
    discardPeriodicTasks();
  }));

  it('previews the style the form sets, saying when it cannot', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.form.patchValue({ theme: 'MODERN', accentColor: '#1F4E79' });
    billing.stylePreview.and.returnValue(of({ image: new Blob(['png'], { type: 'image/png' }), pages: 1 }));
    component.preview();
    expect(billing.stylePreview).toHaveBeenCalledWith(jasmine.objectContaining({ theme: 'MODERN', accentColor: '#1F4E79' }), false, 1);

    // The quotes' own colour and layout, previewed on a quote, sent with the form, and taken back.
    component.setOwnQuoteStyle(true);
    expect(component.form.value.quoteTheme).toBe('MODERN');
    component.setQuoteAccent({ target: { value: '#7a1f1f' } } as unknown as Event);
    component.form.patchValue({ quoteTheme: 'CLASSIC' });
    component.preview(true);
    expect(billing.stylePreview).toHaveBeenCalledWith(jasmine.objectContaining({ theme: 'MODERN', quoteTheme: 'CLASSIC',
      quoteAccentColor: '#7A1F1F' }), true, 1);
    component.setQuoteAccent({ target: { value: '#ffee88' } } as unknown as Event);
    expect(component.quoteAccentTooPale).toBeTrue();
    component.setOwnQuoteStyle(false);
    expect(component.quoteAccentTooPale).toBeFalse();
    component.preview();
    expect(billing.stylePreview).toHaveBeenCalledWith(jasmine.objectContaining({ quoteTheme: null, quoteAccentColor: null }), false, 1);
    expect(component.previewUrls[0]).toContain('blob:');
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-billing-preview] img')).not.toBeNull();
    billing.stylePreview.and.returnValue(throwError(() => new Error('down')));
    component.preview();
    expect(notifications.error).toHaveBeenCalledWith('profile.billing.previewError');
    component.form.patchValue({ iban: 'FR76 1234' });
    component.preview();
    expect(billing.stylePreview).toHaveBeenCalledTimes(4);
    fixture.destroy();
  });

  /** A file input's change event, with the files given (none for a cancelled choice). */
  function picked(...files: File[]): Event {
    const input = document.createElement('input');
    input.type = 'file';
    input.multiple = true;
    const transfer = new DataTransfer();
    files.forEach(file => transfer.items.add(file));
    input.files = transfer.files;
    return { target: input } as unknown as Event;
  }

  const refused = (message: string) => throwError(() => new HttpErrorResponse({ status: 400, error: { message } }));

  it('does nothing for a cancelled choice, and says why an upload is refused', () => {
    const component = create().componentInstance;
    component.uploadLogo(picked());
    component.uploadTermsFile(picked());
    component.uploadLetterhead(picked());
    component.uploadFont(picked());
    expect(billing.uploadLogo).not.toHaveBeenCalled();
    expect(billing.uploadTermsFile).not.toHaveBeenCalled();
    expect(billing.uploadLetterhead).not.toHaveBeenCalled();
    expect(billing.uploadFont).not.toHaveBeenCalled();

    billing.uploadLogo.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400 })));
    component.uploadLogo(picked(new File(['png'], 'logo.png', { type: 'image/png' })));
    expect(component.uploadingLogo).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('profile.billing.logoRefused');
    billing.uploadTermsFile.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400 })));
    component.uploadTermsFile(picked(new File(['%PDF'], 'cgv.pdf', { type: 'application/pdf' })));
    expect(notifications.error).toHaveBeenCalledWith('profile.billing.termsFileRefused');

    const letterhead = new File(['%PDF'], 'papier.pdf', { type: 'application/pdf' });
    for (const [message, key] of [['Not A4', 'letterheadSize'], ['Fonts must embed', 'letterheadFonts'], ['one or two pages', 'letterheadPages'],
      ['other', 'letterheadRefused']]) {
      billing.uploadLetterhead.and.returnValue(refused(message));
      component.uploadLetterhead(picked(letterhead));
      expect(notifications.error).toHaveBeenCalledWith(`profile.billing.${key}`);
    }
    billing.uploadLetterhead.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.uploadLetterhead(picked(letterhead));
    expect(notifications.error).toHaveBeenCalledWith('profile.billing.letterheadRefused');

    const font = new File(['ttf'], 'Inter.ttf');
    for (const [message, key] of [['The licence forbids embedding', 'fontLicence'], ['CFF outlines', 'fontCff'],
      ['The font lacks letters', 'fontLetters'], ['other', 'fontRefused']]) {
      billing.uploadFont.and.returnValue(refused(message));
      component.uploadFont(picked(font));
      expect(notifications.error).toHaveBeenCalledWith(`profile.billing.${key}`);
    }
    expect(component.uploadingFont).toBeFalse();
  });

  it('takes the bold face named so among two font files, else the second', () => {
    const component = create().componentInstance;
    billing.uploadFont.and.returnValue(of({ ...defaults, fontFamily: 'Inter', font: 'CUSTOM' }));
    const regular = new File(['ttf'], 'Inter-Regular.ttf');
    const bold = new File(['ttf'], 'Inter-Gras.ttf');
    component.uploadFont(picked(bold, regular));
    expect(billing.uploadFont).toHaveBeenCalledWith(regular, bold);
    const other = new File(['ttf'], 'Inter-Second.ttf');
    component.uploadFont(picked(regular, other));
    expect(billing.uploadFont).toHaveBeenCalledWith(regular, other);
    expect(component.fontFamily).toBe('Inter');
  });

  it('opens nothing without a letterhead or terms, and says when one cannot be opened or removed', () => {
    const component = create().componentInstance;
    component.letterheadId = null;
    component.termsFileId = null;
    component.openLetterhead();
    component.openTermsFile();
    expect(billing.letterhead).not.toHaveBeenCalled();
    expect(billing.termsFile).not.toHaveBeenCalled();

    component.letterheadId = 3;
    component.termsFileId = 4;
    billing.letterhead.and.returnValue(throwError(() => new HttpErrorResponse({ status: 404 })));
    billing.termsFile.and.returnValue(throwError(() => new HttpErrorResponse({ status: 404 })));
    component.openLetterhead();
    component.openTermsFile();
    expect(notifications.error.calls.allArgs().filter(([key]) => key === 'profile.billing.loadError').length).toBe(2);

    const failing = throwError(() => new HttpErrorResponse({ status: 500 }));
    billing.removeLetterhead.and.returnValue(failing);
    billing.removeTermsFile.and.returnValue(failing);
    billing.removeFont.and.returnValue(failing);
    billing.removeLogo.and.returnValue(failing);
    component.removeLetterhead();
    component.removeTermsFile();
    component.removeFont();
    component.removeLogo();
    expect(notifications.error.calls.allArgs().filter(([key]) => key === 'common.deleteError').length).toBe(4);
    expect(component.letterheadId).toBe(3);
    expect(component.termsFileId).toBe(4);
  });

  it('handles 409 conflict reload on save, multi-page previews, and client-side upload guards', () => {
    const fixture = create(of({ ...defaults, version: 5, quoteTheme: 'CLASSIC' }));
    const component = fixture.componentInstance;

    // 409 conflict triggers reload action
    notifications.errorWithAction.and.returnValue(of(undefined));
    billing.saveIdentity.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    billing.identity.and.returnValue(of({ ...defaults, version: 6, legalName: 'Refreshed Corp' }));
    component.save();
    expect(notifications.errorWithAction).toHaveBeenCalledWith('errors.recordChangedMeanwhile', 'common.reload', 8000);
    expect(component.form.value.legalName).toBe('Refreshed Corp');

    // Multi-page stylePreview fetches pages 1..3
    spyOn(URL, 'createObjectURL').and.returnValue('blob:page');
    spyOn(URL, 'revokeObjectURL');
    billing.stylePreview.and.returnValue(of({ image: new Blob(['png']), pages: 3 }));
    component.preview(true);
    expect(billing.stylePreview).toHaveBeenCalledTimes(3);
    expect(component.previewUrls.length).toBe(3);
    expect(component.previewPages).toBe(3);

    // Client-side file type / count guards
    notifications.error.calls.reset();
    component.uploadLogo(picked(new File(['gif'], 'logo.gif', { type: 'image/gif' })));
    expect(notifications.error).toHaveBeenCalledWith('profile.billing.logoRefused');

    component.uploadTermsFile(picked(new File(['txt'], 'cgv.txt', { type: 'text/plain' })));
    expect(notifications.error).toHaveBeenCalledWith('profile.billing.termsFileRefused');

    component.uploadLetterhead(picked(new File(['txt'], 'head.txt', { type: 'text/plain' })));
    expect(notifications.error).toHaveBeenCalledWith('profile.billing.letterheadRefused');

    component.uploadFont(picked(new File(['woff'], 'Inter.woff')));
    expect(notifications.error).toHaveBeenCalledWith('profile.billing.fontRefused');

    component.uploadFont(picked(new File(['a'], 'a.ttf'), new File(['b'], 'b.ttf'), new File(['c'], 'c.ttf')));
    expect(billing.uploadFont).not.toHaveBeenCalled();

    fixture.destroy();
  });

  it('handles empty file inputs, ownQuoteStyle toggle, pale quote accent, uploadFont non-400 error, and letterhead/logo error paths', () => {
    const fixture = create(of({ ...defaults, logoId: 5, quoteTheme: null, quoteAccentColor: '' }));
    const component = fixture.componentInstance;

    // Empty file lists return early without errors
    const emptyInput = document.createElement('input');
    emptyInput.type = 'file';
    const emptyEvent = { target: emptyInput } as unknown as Event;
    component.uploadLogo(emptyEvent);
    component.uploadTermsFile(emptyEvent);
    component.uploadFont(emptyEvent);
    component.uploadLetterhead(emptyEvent);
    expect(billing.uploadLogo).not.toHaveBeenCalled();
    expect(billing.uploadFont).not.toHaveBeenCalled();

    // ownQuoteStyle toggle on & off + pale quote accent guard
    component.setOwnQuoteStyle(true);
    expect(component.ownQuoteStyle).toBeTrue();
    component.setQuoteAccent({ target: { value: '#ffee88' } } as unknown as Event);
    expect(component.quoteAccentTooPale).toBeTrue();
    component.save();
    expect(billing.saveIdentity).not.toHaveBeenCalled();
    component.setOwnQuoteStyle(false);
    expect(component.quoteAccentTooPale).toBeFalse();

    // Non-400 uploadFont error and two fonts without 'bold' in filename (picks files[1] as bold)
    billing.uploadFont.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.uploadFont(picked(new File(['a'], 'FontA.ttf'), new File(['b'], 'FontB.ttf')));
    expect(notifications.error).toHaveBeenCalledWith('profile.billing.fontRefused');

    // stylePreview error resets previewing flag
    billing.stylePreview.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.preview(false);
    expect(component.previewing).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('profile.billing.previewError');

    fixture.destroy();
  });

  it('covers formIdentity nullable defaults, showLogo dedup/destroyed guard, removeConfirmed cancel, and insertPlaceholder', () => {
    const fixture = create(of({
      ...defaults,
      legalForm: 'MICRO_ENTREPRISE',
      logoId: 9,
      bodyBlocks: [],
      blockStyles: undefined,
      vatExempt: true
    }));
    const component = fixture.componentInstance;

    // showLogo with same id is a no-op; cancel on removeConfirmed skips API calls
    billing.logo.calls.reset();
    component['showLogo'](9);
    expect(billing.logo).not.toHaveBeenCalled();

    confirmDialog.confirm.and.returnValue(of(false));
    component.removeLogo();
    component.removeFont();
    component.removeLetterhead();
    component.removeTermsFile();
    expect(billing.removeLogo).not.toHaveBeenCalled();
    expect(billing.removeFont).not.toHaveBeenCalled();
    expect(billing.removeLetterhead).not.toHaveBeenCalled();
    expect(billing.removeTermsFile).not.toHaveBeenCalled();

    // insertPlaceholder without a focused input element appends to default footer zone
    component.form.patchValue({ footer: 'Left ' });
    component.insertPlaceholder('{{page}}');
    expect(component.form.value.footer).toBe('Left {{page}}');

    // formIdentity handles null/blank fields for non-company legal form (MICRO_ENTREPRISE)
    component.form.patchValue({
      legalName: '   ', siret: '', vatNumber: '', address: '', iban: '', bic: '',
      invoicePrefix: '', quoteTerms: '', accentColor: '', header: '', font: null, theme: null,
      microActivity: null, declarationFrequency: null, incomeTaxFrequency: null, vatRegime: null,
      logoPlacement: null, logoSize: null, footer: '', footerCenter: '', footerRight: '',
      pageHeaderLeft: '', pageHeaderRight: '', invoiceNotes: '', quoteNotes: ''
    });
    const identity = component['formIdentity']();
    expect(identity.legalName).toBeNull();
    expect(identity.shareCapital).toBeNull();
    expect(identity.registration).toBeNull();
    expect(identity.font).toBe('SANS');
    expect(identity.theme).toBe('SIMPLE');
    expect(identity.microActivity).toBe('BNC_SSI');
    expect(identity.logoPlacement).toBe('LEFT');
    expect(identity.logoSize).toBe('MEDIUM');

    fixture.destroy();
  });

  it('handles destroyed guards on async logo/preview, null-body 400 errors, save-in-flight guard, and 409 reload failure', () => {
    const fixture = create(of({ ...defaults, version: 2 }));
    const component = fixture.componentInstance;

    // 400 with null error body on letterhead & font
    billing.uploadLetterhead.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400, error: null })));
    component.uploadLetterhead(picked(new File(['%PDF'], 'h.pdf', { type: 'application/pdf' })));
    expect(notifications.error).toHaveBeenCalledWith('profile.billing.letterheadRefused');

    billing.uploadFont.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400, error: null })));
    component.uploadFont(picked(new File(['ttf'], 'a.ttf')));
    expect(notifications.error).toHaveBeenCalledWith('profile.billing.fontRefused');

    // save() while already saving returns early
    component.saving = true;
    component.save();
    expect(billing.saveIdentity).not.toHaveBeenCalled();
    component.saving = false;

    // 409 reload failing silently does not throw
    notifications.errorWithAction.and.returnValue(of(undefined));
    billing.saveIdentity.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    billing.identity.and.returnValue(throwError(() => new Error('offline')));
    component.save();
    expect(notifications.errorWithAction).toHaveBeenCalled();

    // showLogo error & destroyed guard on logo and stylePreview
    billing.logo.and.returnValue(throwError(() => new Error('down')));
    component['showLogo'](88);
    expect(component.logoUrl).toBeNull();

    const logo$ = new (class {
      sub?: (v: Blob) => void;
      subscribe(o: { next: (v: Blob) => void }) { this.sub = o.next; return { unsubscribe: () => undefined }; }
    })();
    billing.logo.and.returnValue(logo$ as never);
    component['showLogo'](89);
    const preview$ = new (class {
      sub?: (v: { image: Blob; pages: number }) => void;
      pipe() { return this; }
      subscribe(o: { next: (v: { image: Blob; pages: number }) => void }) { this.sub = o.next; return { unsubscribe: () => undefined }; }
    })();
    billing.stylePreview.and.returnValue(preview$ as never);
    component.preview(false);

    fixture.destroy();
    logo$.sub?.(new Blob(['png']));
    preview$.sub?.({ image: new Blob(['png']), pages: 1 });
    expect(component.logoUrl).toBeNull();
    expect(component.previewUrls).toEqual([]);
  });

  it('covers UNSAVED_PART provider, undefined upload metadata fallbacks, null form defaults, and company registration blank trim', () => {
    const bare: BillingIdentity = {
      legalName: null, legalForm: 'SASU', siret: null, vatNumber: null, vatExempt: false,
      vatRate: 20, shareCapital: null, registration: null, address: null, iban: null, bic: null,
      paymentTermDays: 30, invoicePrefix: null, complete: false
    };
    const fixture = create(of(bare));
    const component = fixture.componentInstance;

    // Resolve UNSAVED_PART forwardRef provider
    expect(fixture.debugElement.injector.get(UNSAVED_PART)).toBe(component);

    // Upload responses omitting optional ids / font fall back cleanly
    billing.uploadLogo.and.returnValue(of({ ...bare, logoId: undefined }));
    component.uploadLogo(picked(new File(['png'], 'logo.png', { type: 'image/png' })));
    expect(component.logoUrl).toBeNull();

    billing.uploadTermsFile.and.returnValue(of({ ...bare, quoteTermsFileId: undefined }));
    component.uploadTermsFile(picked(new File(['%PDF'], 'cgv.pdf', { type: 'application/pdf' })));
    expect(component.termsFileId).toBeNull();

    billing.uploadLetterhead.and.returnValue(of({ ...bare, letterheadId: undefined }));
    component.uploadLetterhead(picked(new File(['%PDF'], 'head.pdf', { type: 'application/pdf' })));
    expect(component.letterheadId).toBeNull();

    // uploadFont with null files list, duplicate identical File objects, and undefined font/fontFamily/letterheadId response
    component.uploadFont({ target: { files: null, value: '' } } as unknown as Event);
    const sameFont = new File(['ttf'], 'Inter-Bold.ttf');
    billing.uploadFont.and.returnValue(of({ ...bare, fontFamily: undefined, letterheadId: undefined, font: undefined }));
    component.uploadFont({ target: { files: [sameFont, sameFont], value: '' } } as unknown as Event);
    expect(component.fontFamily).toBeNull();
    expect(component.form.value.font).toBe('CUSTOM');

    // removeFont with undefined font falls back to SANS
    billing.removeFont.and.returnValue(of({ ...bare, font: undefined }));
    component.removeFont();
    expect(component.form.value.font).toBe('SANS');

    // setOwnQuoteStyle(true) when theme & accentColor are null, and formIdentity with ownQuoteStyle + blank SASU registration
    component.form.patchValue({ theme: null, accentColor: null, registration: '   ' });
    component.setOwnQuoteStyle(true);
    expect(component.form.value.quoteTheme).toBe('SIMPLE');
    expect(component.form.value.quoteAccentColor).toBe('');
    component.form.patchValue({ quoteTheme: null, quoteAccentColor: '' });
    const built = component['formIdentity']();
    expect(built.registration).toBeNull();
    expect(built.quoteTheme).toBeNull();
    expect(built.quoteAccentColor).toBeNull();

    // insertPlaceholder when footer control value is null
    component.form.patchValue({ footer: null });
    component.insertPlaceholder('{{page}}');
    expect(component.form.value.footer).toBe('{{page}}');

    fixture.destroy();
  });
});
