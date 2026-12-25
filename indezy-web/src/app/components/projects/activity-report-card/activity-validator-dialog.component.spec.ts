import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { EMPTY, Subject, of, throwError } from 'rxjs';
import fr from '../../../../assets/i18n/fr.json';
import { ContactDto } from '../../../models';
import { AuthService } from '../../../services/auth/auth.service';
import { ContactService } from '../../../services/contact/contact.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ActivityValidatorDialogComponent, ActivityValidatorDialogData } from './activity-validator-dialog.component';

describe('ActivityValidatorDialogComponent', () => {
  let contacts: jasmine.SpyObj<ContactService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let dialogRef: jasmine.SpyObj<MatDialogRef<ActivityValidatorDialogComponent>>;
  let backdrop$: Subject<MouseEvent>;

  const jean: ContactDto = { id: 12, firstName: 'Jean', lastName: 'Dupont', email: 'jean@capgemini.example', clientId: 5 };
  const nameless: ContactDto = { id: 13, firstName: 'Léa', lastName: 'Martin', email: null, clientId: 3, clientName: 'Société Générale' };

  function create(data: Partial<ActivityValidatorDialogData> = {}, byClient: Record<number, ContactDto[] | Error> = { 5: [jean], 3: [nameless] }):
    ComponentFixture<ActivityValidatorDialogComponent> {
    contacts = jasmine.createSpyObj('ContactService', ['getByClientId', 'create']);
    contacts.getByClientId.and.callFake((clientId: number) => {
      const found = byClient[clientId];
      return found instanceof Error ? throwError(() => found) : of(found ?? []);
    });
    notifications = jasmine.createSpyObj('NotificationService', ['error']);
    backdrop$ = new Subject<MouseEvent>();
    dialogRef = Object.assign(Object.create(MatDialogRef.prototype), {
      close: jasmine.createSpy('close'),
      backdropClick: () => backdrop$.asObservable(),
      keydownEvents: () => EMPTY,
      afterClosed: () => EMPTY
    });
    TestBed.configureTestingModule({
      imports: [ActivityValidatorDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MAT_DIALOG_DATA, useValue: { companies: [{ id: 5, name: 'Capgemini' }, { id: 3, name: 'Société Générale' }], sending: true, ...data } },
        { provide: MatDialogRef, useValue: dialogRef },
        { provide: ContactService, useValue: contacts },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: { confirm: () => of(true) } },
        { provide: AuthService, useValue: { getUser: () => ({ id: 1 }) } }
      ]
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('fr', fr);
    translate.use('fr');
    const fixture = TestBed.createComponent(ActivityValidatorDialogComponent);
    fixture.detectChanges();
    return fixture;
  }

  function text(fixture: ComponentFixture<ActivityValidatorDialogComponent>): string {
    fixture.detectChanges();
    return (fixture.nativeElement as HTMLElement).innerText.replace(/\s+/g, ' ');
  }

  it('lists the ESN and client contacts, those without an email disabled, the first with one chosen', () => {
    const fixture = create();

    expect(contacts.getByClientId).toHaveBeenCalledWith(5, true);
    expect(contacts.getByClientId).toHaveBeenCalledWith(3, true);
    expect(text(fixture)).toContain('Jean Dupont · jean@capgemini.example · Capgemini');
    expect(text(fixture)).toContain('Léa Martin · sans e-mail · Société Générale');
    expect(fixture.nativeElement.querySelector('[data-validator-contact="13"] input').disabled).toBeTrue();

    (fixture.nativeElement.querySelector('[data-validator-confirm]') as HTMLButtonElement).click();
    expect(dialogRef.close).toHaveBeenCalledWith({ contactId: 12, name: 'Jean Dupont' });
  });

  it('sends without an email when asked, an option only on sending', () => {
    const fixture = create();
    (fixture.nativeElement.querySelector('[data-validator-without]') as HTMLButtonElement).click();
    expect(dialogRef.close).toHaveBeenCalledWith({ contactId: null });
    TestBed.resetTestingModule();

    const choosing = create({ sending: false, contactId: 12 });
    expect(choosing.nativeElement.querySelector('[data-validator-without]')).toBeNull();
    expect(text(choosing)).toContain('Enregistrer');
    expect(choosing.componentInstance.form.controls.contactId.value).toBe(12);
  });

  it('adds the validator as a new contact when none has an email', () => {
    const fixture = create({}, { 5: [], 3: [nameless] });
    const component = fixture.componentInstance;
    expect(text(fixture)).toContain('Aucun contact avec une adresse e-mail chez Capgemini, Société Générale');
    expect(component.form.controls.contactId.value).toBe(component.newContact);
    expect(component.canConfirm).toBeFalse();

    component.form.controls.added.patchValue({ firstName: ' Paul ', lastName: '', email: 'paul@capgemini.example' });
    contacts.create.and.returnValue(of({ ...jean, id: 20, firstName: 'Paul', lastName: null }));
    component.confirm();

    expect(contacts.create).toHaveBeenCalledWith({ firstName: 'Paul', lastName: null, email: 'paul@capgemini.example', clientId: 5,
      freelanceId: 1 });
    expect(dialogRef.close).toHaveBeenCalledWith({ contactId: 20, name: 'Paul' });
  });

  it('says when the contacts could not be read or the contact not added', () => {
    const fixture = create({}, { 5: new Error('down'), 3: [] });
    const component = fixture.componentInstance;
    expect(text(fixture)).toContain('Les contacts n\'ont pas pu être chargés');

    component.form.controls.added.patchValue({ firstName: 'Paul', email: 'paul@capgemini.example' });
    contacts.create.and.returnValue(throwError(() => new Error('down')));
    component.confirm();

    expect(notifications.error).toHaveBeenCalledWith('activityReports.validator.contactError');
    expect(component.isSaving).toBeFalse();
    expect(dialogRef.close).not.toHaveBeenCalled();
  });

  it('lets the user designate an optional second client/ESN approver contact', () => {
    const claire: ContactDto = { id: 15, firstName: 'Claire', lastName: 'Bernard', email: 'claire@sg.example', clientId: 3, clientName: 'Société Générale' };
    const fixture = create({ sending: false, contactId: 12, secondaryContactId: 15 }, { 5: [jean], 3: [claire, nameless] });
    const component = fixture.componentInstance;

    expect(component.secondaryCandidates.map(contact => contact.id)).toEqual([15]);
    expect(component.form.controls.secondaryContactId.value).toBe(15);

    component.confirm();
    expect(dialogRef.close).toHaveBeenCalledWith({
      contactId: 12,
      name: 'Jean Dupont',
      secondaryContactId: 15,
      secondaryName: 'Claire Bernard'
    });
  });

  it('clears validators, resets duplicate secondary on primary change, and creates new primary and secondary contacts', () => {
    const claire: ContactDto = { id: 15, firstName: 'Claire', lastName: 'Bernard', email: 'claire@sg.example', clientId: 3, clientName: 'Société Générale' };
    const fixture = create({ sending: false, contactId: 12, secondaryContactId: 15 }, { 5: [jean], 3: [claire] });
    const component = fixture.componentInstance;

    // Switching primary to the secondary automatically clears secondaryContactId
    component.form.controls.contactId.setValue(15);
    expect(component.form.controls.secondaryContactId.value).toBeNull();

    // Confirming after clearing an existing secondary emits secondaryContactId: null
    component.confirm();
    expect(dialogRef.close).toHaveBeenCalledWith({ contactId: 15, name: 'Claire Bernard', secondaryContactId: null });

    // Clear validator button closes with both null
    dialogRef.close.calls.reset();
    component.clearValidator();
    expect(dialogRef.close).toHaveBeenCalledWith({ contactId: null, secondaryContactId: null });

    // Create new primary AND new secondary contacts simultaneously
    dialogRef.close.calls.reset();
    component.form.controls.contactId.setValue(component.newContact);
    component.form.controls.secondaryContactId.setValue(component.newContact);
    expect(component.canConfirm).toBeFalse();
    component.confirm();
    expect(contacts.create).not.toHaveBeenCalled();

    component.form.controls.added.patchValue({ firstName: 'Marc', lastName: 'Lenoir', email: 'marc@cap.example', clientId: 5 });
    component.form.controls.addedSecondary.patchValue({ firstName: 'Sophie', lastName: '', email: 'sophie@sg.example', clientId: 3 });
    contacts.create.and.returnValues(
      of({ ...jean, id: 30, firstName: 'Marc', lastName: 'Lenoir' }),
      of({ ...claire, id: 31, firstName: 'Sophie', lastName: null })
    );
    component.confirm();
    expect(dialogRef.close).toHaveBeenCalledWith({
      contactId: 30, name: 'Marc Lenoir',
      secondaryContactId: 31, secondaryName: 'Sophie'
    });

    // Empty companies list still loads cleanly with newContact selected
    TestBed.resetTestingModule();
    const emptyFixture = create({ companies: [], sending: true }, {});
    expect(emptyFixture.componentInstance.loaded).toBeTrue();
    expect(emptyFixture.componentInstance.form.controls.contactId.value).toBe(emptyFixture.componentInstance.newContact);

    // Backdrop clicks evaluate askBeforeClosing predicate across clean, added-dirty, secondary-dirty, and saving states
    const comp = emptyFixture.componentInstance;
    backdrop$.next(new MouseEvent('click'));
    comp.form.controls.added.markAsDirty();
    backdrop$.next(new MouseEvent('click'));
    comp.form.controls.added.markAsPristine();
    comp.form.controls.addedSecondary.markAsDirty();
    backdrop$.next(new MouseEvent('click'));
    comp.isSaving = true;
    backdrop$.next(new MouseEvent('click'));
    expect(dialogRef.close).toHaveBeenCalledTimes(4);
  });
});
