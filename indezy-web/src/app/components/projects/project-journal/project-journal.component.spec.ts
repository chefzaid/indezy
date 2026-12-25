import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { Observable, of, throwError } from 'rxjs';
import { ContactDto, ContactInteraction } from '../../../models/contact.models';
import { ProjectDto, ProjectNote } from '../../../models';
import { ContactService } from '../../../services/contact/contact.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProjectService } from '../../../services/project/project.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { toIsoDate } from '../../../shared/locale/app-locale';
import { DictationHandlers, DictationService } from '../../../shared/services/dictation.service';
import { ProjectJournalComponent } from './project-journal.component';

describe('ProjectJournalComponent', () => {
  const mission = { id: 12, role: 'Développeur Java', dailyRate: 650, clientId: 3, middlemanId: 8 } as ProjectDto;
  const notes: ProjectNote[] = [
    { id: 5, projectId: 12, content: '**Relance** envoyée', createdAt: '2026-10-21T09:30:00' },
    { id: 4, projectId: 12, content: 'Premier contact', createdAt: '2026-10-19T14:00:00' }
  ];
  const call: ContactInteraction = { id: 30, contactId: 9, contactName: 'Nadia Kaci', occurredOn: '2026-10-20', channel: 'PHONE',
    direction: 'OUTGOING', replied: true, summary: 'Point sur le budget', projectId: 12 };
  const nadia: ContactDto = { id: 9, firstName: 'Nadia', lastName: 'Kaci', clientId: 8, clientName: 'Esn' };
  const alice: ContactDto = { id: 2, firstName: 'Alice', clientId: 3, clientName: 'Acme' };

  let fixture: ComponentFixture<ProjectJournalComponent>;
  let component: ProjectJournalComponent;
  let projectService: jasmine.SpyObj<ProjectService>;
  let contacts: jasmine.SpyObj<ContactService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirmDialog: jasmine.SpyObj<ConfirmDialogService>;
  let dictation: jasmine.SpyObj<DictationService>;
  let handlers: DictationHandlers | null;

  function create(project: ProjectDto = mission, before: () => void = () => undefined,
                  exchanges: Observable<ContactInteraction[]> = of([call])): void {
    projectService = jasmine.createSpyObj('ProjectService', ['getProjectNotes', 'addProjectNote', 'updateProjectNote', 'deleteProjectNote']);
    projectService.getProjectNotes.and.returnValue(of([...notes]));
    contacts = jasmine.createSpyObj('ContactService', ['getByClientId', 'getProjectInteractions', 'addInteraction', 'updateInteraction', 'deleteInteraction']);
    contacts.getByClientId.and.callFake((clientId: number) => of(clientId === 3 ? [alice] : [nadia]));
    contacts.getProjectInteractions.and.returnValue(exchanges);
    notifications = jasmine.createSpyObj('NotificationService', ['error']);
    confirmDialog = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    confirmDialog.confirm.and.returnValue(of(true));
    handlers = null;
    let listening = false;
    dictation = jasmine.createSpyObj('DictationService', ['supported', 'listening', 'start', 'stop']);
    dictation.supported.and.returnValue(true);
    dictation.listening.and.callFake(() => listening);
    dictation.start.and.callFake((_language: string, given: DictationHandlers) => {
      handlers = given;
      listening = true;
      return true;
    });
    dictation.stop.and.callFake(() => {
      listening = false;
      handlers?.ended(null);
    });
    before();
    TestBed.configureTestingModule({
      imports: [ProjectJournalComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: ProjectService, useValue: projectService },
        { provide: ContactService, useValue: contacts },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirmDialog },
        { provide: DictationService, useValue: dictation }
      ]
    });
    fixture = TestBed.createComponent(ProjectJournalComponent);
    component = fixture.componentInstance;
    fixture.componentRef.setInput('project', project);
    fixture.detectChanges();
  }

  function element(): HTMLElement {
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('merges the notes and the exchanges about the opportunity, newest first', () => {
    create();
    const entries = Array.from(element().querySelectorAll('.journal-entry'));

    expect(projectService.getProjectNotes).toHaveBeenCalledWith(12);
    expect(contacts.getProjectInteractions).toHaveBeenCalledWith(12);
    expect(entries.length).toBe(3);
    expect(entries[0].querySelector('.journal-content strong')?.textContent).toBe('Relance');
    expect(entries[1].classList).toContain('exchange-entry');
    expect(entries[1].textContent).toContain('Nadia Kaci');
    expect(entries[1].textContent).toContain('Point sur le budget');
    expect(entries[1].querySelector('a')!.getAttribute('href')).toBe('/contacts/9');
    expect(entries[2].textContent).toContain('Premier contact');
    expect(element().textContent).not.toContain('projects.notes.empty');
  });

  it('says which CV an email about the opportunity carried', () => {
    create(mission, () => undefined, of([{ ...call, channel: 'EMAIL', email: { sentAt: '2026-10-20T09:00:00Z', tracked: false, opens: 0,
      cv: { kind: 'VERSION', name: 'ESN Alpha' } } }, { ...call, id: 31, channel: 'EMAIL' }]));
    expect(element().querySelector('[data-journal-cv="30"]')?.textContent).toContain('contacts.interactions.sentEmail.cvVersion');
    expect(element().querySelector('[data-journal-cv="31"]')).toBeNull();
  });

  it('reports notes or exchanges that could not be loaded', () => {
    create(mission, () => projectService.getProjectNotes.and.returnValue(throwError(() => new Error('down'))),
      throwError(() => new Error('down')));

    expect(notifications.error).toHaveBeenCalledWith('projects.notes.loadError');
    expect(notifications.error).toHaveBeenCalledWith('projects.journal.exchangesError');
    expect(element().textContent).toContain('projects.notes.empty');
  });

  it('previews and adds a note at the top of the journal', async () => {
    create();
    const added: ProjectNote = { id: 6, projectId: 12, content: 'Proposition *reçue*', createdAt: '2026-10-22T08:00:00' };
    projectService.addProjectNote.and.returnValue(of(added));
    const textarea = element().querySelector<HTMLTextAreaElement>('.journal-input textarea')!;

    textarea.value = '  Proposition *reçue*  ';
    textarea.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    await fixture.whenStable();
    expect(element().querySelector('.journal-preview em')?.textContent).toBe('reçue');
    element().querySelector<HTMLButtonElement>('.journal-add .journal-actions button[color="primary"]')!.click();

    expect(projectService.addProjectNote).toHaveBeenCalledWith(12, 'Proposition *reçue*');
    expect(component.notes[0]).toEqual(added);
    expect(component.newNoteContent).toBe('');
    expect(component.isSavingNote).toBe(false);
    expect(element().querySelectorAll('.journal-entry').length).toBe(4);
  });

  it('adds no blank note, nor one while another is saved, and keeps one that could not be saved', () => {
    create();
    component.newNoteContent = '   ';
    component.addNote();
    component.newNoteContent = 'Relancer';
    component.isSavingNote = true;
    component.addNote();
    expect(projectService.addProjectNote).not.toHaveBeenCalled();

    component.isSavingNote = false;
    projectService.addProjectNote.and.returnValue(throwError(() => new Error('down')));
    component.addNote();
    expect(notifications.error).toHaveBeenCalledWith('projects.notes.saveError');
    expect(component.newNoteContent).toBe('Relancer');
    expect(component.isSavingNote).toBe(false);
  });

  it("keeps what is being written for the opportunity it is written for, not another one shown in its place", () => {
    create();
    component.newNoteContent = 'Relancer lundi';
    component.startRecording();
    // The same opportunity changed (its stage): what is written stays.
    fixture.componentRef.setInput('project', { ...mission, status: 'INTERVIEW' as ProjectDto['status'] });
    fixture.detectChanges();
    expect(component.newNoteContent).toBe('Relancer lundi');
    expect(component.recording).toBeTrue();

    fixture.componentRef.setInput('project', { ...mission, id: mission.id! + 1 });
    fixture.detectChanges();
    expect(component.newNoteContent).toBe('');
    expect(component.recording).toBeFalse();
  });

  it('deletes a note once confirmed, keeps it otherwise, and reports a failed deletion', () => {
    create();
    projectService.deleteProjectNote.and.returnValues(of(undefined), throwError(() => new Error('down')));

    element().querySelector<HTMLButtonElement>('.journal-delete')!.click();
    expect(confirmDialog.confirm).toHaveBeenCalledWith({ messageKey: 'projects.notes.deleteConfirm', danger: true });
    expect(projectService.deleteProjectNote).toHaveBeenCalledWith(12, 5);
    expect(component.notes.map(note => note.id)).toEqual([4]);

    confirmDialog.confirm.and.returnValue(of(false));
    component.deleteNote(4);
    expect(projectService.deleteProjectNote).toHaveBeenCalledTimes(1);
    confirmDialog.confirm.and.returnValue(of(true));
    component.deleteNote(4);
    expect(notifications.error).toHaveBeenCalledWith('projects.notes.deleteError');
    expect(component.notes.length).toBe(1);
  });

  it('inserts a note template, after what is already typed', () => {
    create();
    component.selectedNoteTemplate = 'callDebrief';
    component.applyNoteTemplate('callDebrief');
    expect(component.newNoteContent).toBe('projects.notes.templates.callDebrief.body');
    expect(component.selectedNoteTemplate).toBe('');

    component.newNoteContent = 'Appel de 10h  \n';
    component.applyNoteTemplate('negotiationSummary');
    expect(component.newNoteContent).toBe('Appel de 10h\n\nprojects.notes.templates.negotiationSummary.body');
    component.applyNoteTemplate('');
    expect(component.newNoteContent).toBe('Appel de 10h\n\nprojects.notes.templates.negotiationSummary.body');
  });

  it('records an exchange about the opportunity with a contact of the client or its ESN', () => {
    create();
    contacts.addInteraction.and.returnValue(of(call));

    expect(component.contacts.map(contact => component.nameOf(contact))).toEqual(['Alice', 'Nadia Kaci']);
    element().querySelector<HTMLButtonElement>('.record-exchange')!.click();
    expect(component.exchangeForm.getRawValue().contactId).toBeNull();
    component.recordExchange();
    expect(contacts.addInteraction).not.toHaveBeenCalled();

    component.exchangeForm.patchValue({ contactId: 9, channel: 'LINKEDIN', answered: false, summary: '  Relance  ' });
    component.recordExchange();

    expect(contacts.addInteraction).toHaveBeenCalledWith(9, { occurredOn: toIsoDate(new Date()), channel: 'LINKEDIN', direction: 'OUTGOING',
      replied: false, summary: 'Relance', projectId: 12 });
    expect(component.recording).toBe(false);
    expect(contacts.getProjectInteractions).toHaveBeenCalledTimes(2);
  });

  it('keeps no answer on an exchange the contact started, and reports one that could not be saved', () => {
    create({ ...mission, middlemanId: undefined });
    contacts.addInteraction.and.returnValue(throwError(() => new Error('down')));

    component.startRecording();
    expect(component.exchangeForm.getRawValue().contactId).toBe(2);
    component.exchangeForm.patchValue({ direction: 'INCOMING', answered: true, summary: ' ' });
    component.recordExchange();

    expect(contacts.addInteraction).toHaveBeenCalledWith(2, jasmine.objectContaining({ direction: 'INCOMING', replied: null,
      summary: null }));
    expect(notifications.error).toHaveBeenCalledWith('contacts.interactions.saveError');
    expect(component.recording).toBe(true);
    expect(component.isSavingExchange).toBe(false);
  });

  it('says how to add a contact when the client has none', () => {
    create({ ...mission, clientId: undefined, middlemanId: undefined });

    component.startRecording();

    expect(contacts.getByClientId).not.toHaveBeenCalled();
    expect(element().textContent).toContain('projects.journal.noContacts');
  });

  it('dictates into the note, after what is typed, and says when the microphone is refused', () => {
    create();
    component.newNoteContent = 'Appel avec Léa.';
    (element().querySelector('[data-dictate]') as HTMLButtonElement).click();
    expect(dictation.start).toHaveBeenCalledTimes(1);
    handlers!.interim('elle rappelle');
    expect(element().querySelector('[data-dictation-status]')?.textContent).toContain('elle rappelle');
    handlers!.final('Elle rappelle lundi.');
    expect(component.newNoteContent).toBe('Appel avec Léa. Elle rappelle lundi.');
    component.toggleDictation();
    expect(dictation.stop).toHaveBeenCalled();
    expect(component.hearing).toBe('');
    expect(element().querySelector('[data-dictation-status]')).toBeNull();

    component.toggleDictation();
    handlers!.ended('not-allowed');
    expect(notifications.error).toHaveBeenCalledWith('projects.notes.dictationDenied');
    handlers!.ended('network');
    expect(notifications.error).toHaveBeenCalledWith('projects.notes.dictationFailed');
    handlers!.ended('no-speech');
    expect(notifications.error).toHaveBeenCalledTimes(2);
    fixture.destroy();
  });

  it('offers no dictation where the browser has none', () => {
    create(mission, () => dictation.supported.and.returnValue(false));
    expect(element().querySelector('[data-dictate]')).toBeNull();
  });

  it('filters entries, flags do-not-contact contacts, edits notes, and edits/deletes exchanges', () => {
    const dncContact: ContactDto = { id: 77, firstName: 'Paul', clientId: 3, doNotContact: true };
    create(mission, () => {
      contacts.getByClientId.and.callFake((clientId: number) => of(clientId === 3 ? [alice, dncContact] : [nadia]));
    });

    // Timeline filter: all / notes / exchanges
    expect(component.filteredEntries.length).toBe(3);
    component.filter = 'notes';
    expect(component.filteredEntries.every(e => e.kind === 'note')).toBeTrue();
    component.filter = 'exchanges';
    expect(component.filteredEntries.every(e => e.kind === 'exchange')).toBeTrue();
    component.filter = 'all';

    // DNC warning getter
    expect(component.selectedContactDnc).toBeUndefined();
    component.exchangeForm.controls.contactId.setValue(77);
    expect(component.selectedContactDnc?.id).toBe(77);
    component.exchangeForm.controls.contactId.setValue(2);
    expect(component.selectedContactDnc).toBeUndefined();

    // Edit note: blank guard, cancel, success, error
    component.startEditNote(notes[0]);
    expect(component.editingNoteId).toBe(5);
    component.editingNoteContent = '   ';
    component.saveEditNote(notes[0]);
    expect(projectService.updateProjectNote).not.toHaveBeenCalled();

    component.editingNoteContent = 'Updated note';
    projectService.updateProjectNote.and.returnValue(of({ ...notes[0], content: 'Updated note' }));
    component.saveEditNote(notes[0]);
    expect(component.notes[0].content).toBe('Updated note');
    expect(component.editingNoteId).toBeNull();

    component.startEditNote(notes[1]);
    projectService.updateProjectNote.and.returnValue(throwError(() => new Error('down')));
    component.saveEditNote(notes[1]);
    expect(notifications.error).toHaveBeenCalledWith('projects.notes.saveError');
    expect(component.isSavingNote).toBeFalse();
    component.cancelEditNote();
    expect(component.editingNoteId).toBeNull();

    // Deleting a note being edited cancels edit mode
    component.startEditNote(notes[1]);
    projectService.deleteProjectNote.and.returnValue(of(undefined));
    component.deleteNote(4);
    expect(component.editingNoteId).toBeNull();

    // Edit exchange + cancel + update
    component.startEditExchange({ ...call, id: undefined });
    expect(component.editingExchangeId).toBeNull();
    component.startEditExchange(call);
    expect(component.editingExchangeId).toBe(30);
    expect(component.exchangeForm.controls.contactId.disabled).toBeTrue();
    contacts.updateInteraction.and.returnValue(of(call));
    component.recordExchange();
    expect(contacts.updateInteraction).toHaveBeenCalledWith(9, 30, jasmine.objectContaining({ projectId: 12 }));
    expect(component.recording).toBeFalse();
    expect(component.exchangeForm.controls.contactId.enabled).toBeTrue();

    // Delete exchange: missing id guard, cancel, error, success (while editing)
    component.deleteExchange({ ...call, id: undefined });
    expect(contacts.deleteInteraction).not.toHaveBeenCalled();

    confirmDialog.confirm.and.returnValue(of(false));
    component.deleteExchange(call);
    expect(contacts.deleteInteraction).not.toHaveBeenCalled();

    confirmDialog.confirm.and.returnValue(of(true));
    contacts.deleteInteraction.and.returnValue(throwError(() => new Error('down')));
    component.deleteExchange(call);
    expect(notifications.error).toHaveBeenCalledWith('contacts.interactions.deleteError');

    component.startEditExchange(call);
    contacts.deleteInteraction.and.returnValue(of(undefined));
    component.deleteExchange(call);
    expect(component.exchanges).toEqual([]);
    expect(component.editingExchangeId).toBeNull();

    // Dictation into empty note, startEditExchange with undefined replied/summary, and contact load error fallback
    component.newNoteContent = '';
    component.toggleDictation();
    handlers!.final('Premier point.');
    expect(component.newNoteContent).toBe('Premier point.');
    component.toggleDictation();

    component.startEditExchange({ ...call, replied: undefined, summary: undefined });
    expect(component.exchangeForm.controls.answered.value).toBeNull();
    expect(component.exchangeForm.controls.summary.value).toBe('');

    contacts.getByClientId.and.returnValue(throwError(() => new Error('down')));
    component.project = { ...mission, id: 99 };
    component.ngOnChanges();
    expect(component.contacts).toEqual([]);
  });
});
