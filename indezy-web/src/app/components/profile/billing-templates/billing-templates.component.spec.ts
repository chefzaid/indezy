import { provideRouter } from '@angular/router';
import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { DocumentTemplate } from '../../../models';
import { BillingService } from '../../../services/billing/billing.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { BillingTemplatesComponent } from './billing-templates.component';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { CopyService } from '../../../shared/services/copy.service';

describe('BillingTemplatesComponent', () => {
  // Each removal is confirmed; a test answers no where it says so.
  let confirmDialog: jasmine.SpyObj<ConfirmDialogService>;
  let billing: jasmine.SpyObj<BillingService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  const invoiceTemplate: DocumentTemplate = { kind: 'INVOICE', fileName: 'modele.docx', uploadedAt: '2026-11-23T10:00:00',
    found: ['invoice.number', '#lines'], unknown: ['iban.inconnu'], missing: ['mentions'] };

  function create(): { component: BillingTemplatesComponent; element: () => HTMLElement } {
    billing = jasmine.createSpyObj('BillingService', ['templates', 'placeholders', 'uploadTemplate', 'removeTemplate', 'templatePreview', 'starterTemplate', 'starterExample']);
    billing.templates.and.returnValue(of([invoiceTemplate]));
    billing.placeholders.and.returnValue(of(['document.number', '#lines', '/lines', 'logo']));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    confirmDialog = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    confirmDialog.confirm.and.returnValue(of(true));
    TestBed.configureTestingModule({
      imports: [BillingTemplatesComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: BillingService, useValue: billing }, { provide: NotificationService, useValue: notifications }, { provide: ConfirmDialogService, useValue: confirmDialog }]
    });
    const fixture = TestBed.createComponent(BillingTemplatesComponent);
    fixture.detectChanges();
    return { component: fixture.componentInstance, element: () => {
      fixture.detectChanges();
      return fixture.nativeElement as HTMLElement;
    } };
  }

  function picked(name: string): Event {
    const input = document.createElement('input');
    input.type = 'file';
    const files = new DataTransfer();
    files.items.add(new File(['PK'], name));
    input.files = files.files;
    return { target: input } as unknown as Event;
  }

  it('shows each template with what it lacks, and the placeholders to copy', () => {
    const { component, element } = create();
    expect(element().querySelector('[data-billing-template="INVOICE"]')?.textContent).toContain('modele.docx');
    expect(element().querySelector('[data-billing-template-unknown]')).not.toBeNull();
    expect(element().querySelector('[data-billing-template-missing]')).not.toBeNull();
    expect(component.template('QUOTE')).toBeUndefined();
    expect(element().querySelectorAll('[data-billing-placeholders] li').length).toBe(4);
    expect(element().querySelector('[data-billing-placeholders] code')?.textContent).toBe('{{document.number}}');
    expect(component.key('#lines')).toBe('lines');
    expect(component.key('/lines')).toBe('linesEnd');
    expect(component.key('seller.name')).toBe('seller_name');
    expect(component.key('^vatExempt')).toBe('not_vatExempt');
    expect(component.key('/vatExempt')).toBe('vatExemptEnd');
    expect(component.missingNames(['mentions', 'lines'])).toBe('mentions, lines');
  });

  it('uploads a template, saying why one is refused, and removes it', () => {
    const { component } = create();
    billing.uploadTemplate.and.returnValue(of({ ...invoiceTemplate, kind: 'QUOTE', fileName: 'devis.docx' }));
    component.upload('QUOTE', picked('devis.docx'));
    expect(billing.uploadTemplate).toHaveBeenCalledWith('QUOTE', jasmine.any(File));
    expect(component.template('QUOTE')?.fileName).toBe('devis.docx');
    expect(notifications.success).toHaveBeenCalledWith('billingTemplates.saved');

    component.upload('QUOTE', picked('devis.odt'));
    expect(notifications.error).toHaveBeenCalledWith('billingTemplates.refused');
    // A fillable PDF form goes up too, refused without fields or with scripts.
    billing.uploadTemplate.and.returnValue(of({ ...invoiceTemplate, kind: 'QUOTE', fileName: 'formulaire.pdf' }));
    component.upload('QUOTE', picked('formulaire.pdf'));
    expect(component.template('QUOTE')?.fileName).toBe('formulaire.pdf');
    billing.uploadTemplate.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400, error: { message: 'This PDF has no form field' } })));
    component.upload('QUOTE', picked('plat.pdf'));
    expect(notifications.error).toHaveBeenCalledWith('billingTemplates.noField');
    billing.uploadTemplate.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400, error: { message: 'This PDF holds scripts' } })));
    component.upload('QUOTE', picked('script.pdf'));
    expect(notifications.error).toHaveBeenCalledWith('billingTemplates.pdfRefused');
    billing.uploadTemplate.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400, error: { message: 'holds no placeholder' } })));
    component.upload('INVOICE', picked('vide.docx'));
    expect(notifications.error).toHaveBeenCalledWith('billingTemplates.noPlaceholder', undefined, { example: '{{invoice.number}}' });
    billing.uploadTemplate.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400, error: { message: 'holds macros' } })));
    component.upload('INVOICE', picked('macro.docx'));
    expect(notifications.error).toHaveBeenCalledWith('billingTemplates.macros');
    component.upload('INVOICE', { target: document.createElement('input') } as unknown as Event);
    expect(billing.uploadTemplate).toHaveBeenCalledTimes(6);

    billing.removeTemplate.and.returnValue(of(undefined));
    // Removed once confirmed only: answered no, the template stays.
    confirmDialog.confirm.and.returnValue(of(false));
    component.remove('INVOICE');
    expect(billing.removeTemplate).not.toHaveBeenCalled();
    expect(confirmDialog.confirm).toHaveBeenCalledWith(jasmine.objectContaining({ messageKey: 'billingTemplates.removeConfirm', danger: true }));
    confirmDialog.confirm.and.returnValue(of(true));
    component.remove('INVOICE');
    expect(component.template('INVOICE')).toBeUndefined();
    billing.removeTemplate.and.returnValue(throwError(() => new Error('down')));
    component.remove('QUOTE');
    expect(notifications.error).toHaveBeenCalledWith('profile.billing.saveError');
  });

  it('copies a placeholder with its braces', () => {
    const { component } = create();
    const copy = spyOn(TestBed.inject(CopyService), 'copy').and.returnValue(true);
    component.copy('client.name');
    expect(copy).toHaveBeenCalledWith('{{client.name}}', 'billingTemplates.copied');
  });

  it('downloads the template filled, saying when it cannot', () => {
    const { component } = create();
    const link = jasmine.createSpyObj('a', ['click']);
    spyOn(document, 'createElement').and.callFake(() => link as never);
    billing.templatePreview.and.returnValue(of(new Blob(['PK'])));
    component.preview('QUOTE');
    expect(billing.templatePreview).toHaveBeenCalledWith('QUOTE');
    expect(link.download).toBe('apercu-modele-devis.docx');
    billing.templatePreview.and.returnValue(of(new Blob(['%PDF'], { type: 'application/pdf' })));
    component.preview('INVOICE');
    expect(link.download).toBe('apercu-modele-facture.pdf');
    // A template to start from, in the app's language.
    billing.starterTemplate.and.returnValue(of(new Blob(['PK'])));
    component.starter('QUOTE');
    expect(billing.starterTemplate).toHaveBeenCalledWith('QUOTE', 'FR', undefined);
    expect(link.download).toBe('modele-devis.docx');
    TestBed.inject(TranslateService).use('en');
    component.starter('INVOICE');
    expect(billing.starterTemplate).toHaveBeenCalledWith('INVOICE', 'EN', undefined);
    expect(link.download).toBe('invoice-template.docx');
    component.starter('INVOICE', 'MODERN');
    expect(billing.starterTemplate).toHaveBeenCalledWith('INVOICE', 'EN', 'MODERN');
    // A filled example, to see what the template becomes.
    billing.starterExample.and.returnValue(of(new Blob(['PK'])));
    component.starterExample('QUOTE');
    expect(billing.starterExample).toHaveBeenCalledWith('QUOTE', 'EN');
    expect(link.download).toBe('quote-example.docx');
    billing.starterExample.and.returnValue(throwError(() => new Error('down')));
    component.starterExample('INVOICE');
    billing.starterTemplate.and.returnValue(throwError(() => new Error('down')));
    component.starter('INVOICE');
    // Each failure says so: counted, as the three say the same.
    const previewErrors = () => notifications.error.calls.allArgs().filter(args => args[0] === 'billingTemplates.previewError').length;
    expect(previewErrors()).toBe(2);
    billing.templatePreview.and.returnValue(throwError(() => new Error('down')));
    component.preview('INVOICE');
    expect(previewErrors()).toBe(3);
  });

  it('covers init errors, French starter/example filenames, generic 500 upload refusal, and translated missing mentions', () => {
    const { component } = create();
    const link = jasmine.createSpyObj('a', ['click']);
    spyOn(document, 'createElement').and.callFake(() => link as never);

    // French filenames for invoice starter and invoice/quote starterExample
    billing.starterTemplate.and.returnValue(of(new Blob(['PK'])));
    component.starter('INVOICE');
    expect(link.download).toBe('modele-facture.docx');

    billing.starterExample.and.returnValue(of(new Blob(['PK'])));
    component.starterExample('INVOICE');
    expect(link.download).toBe('exemple-facture.docx');
    component.starterExample('QUOTE');
    expect(link.download).toBe('exemple-devis.docx');

    TestBed.inject(TranslateService).use('en');
    component.starter('QUOTE');
    expect(link.download).toBe('quote-template.docx');
    component.starterExample('INVOICE');
    expect(link.download).toBe('invoice-example.docx');

    // Non-400 upload error and 400 with unrecognised message fall back to refused
    billing.uploadTemplate.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.upload('INVOICE', picked('ok.docx'));
    expect(notifications.error).toHaveBeenCalledWith('billingTemplates.refused');

    billing.uploadTemplate.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400, error: { message: 'corrupt zip' } })));
    component.upload('INVOICE', picked('ok.docx'));
    expect(notifications.error).toHaveBeenCalledWith('billingTemplates.refused');

    billing.uploadTemplate.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400, error: null })));
    component.upload('INVOICE', picked('ok.docx'));
    expect(notifications.error).toHaveBeenCalledWith('billingTemplates.refused');

    // Translated missing mention uses the translation value
    TestBed.inject(TranslateService).setTranslation('en', { billingTemplates: { missingMentions: { siren: 'SIREN number' } } }, true);
    expect(component.missingNames(['siren', 'unknown'])).toBe('SIREN number, unknown');

    // Init errors clear templates gracefully
    billing.templates.and.returnValue(throwError(() => new Error('down')));
    billing.placeholders.and.returnValue(throwError(() => new Error('down')));
    component.ngOnInit();
    expect(component.templates).toEqual([]);
  });
});
