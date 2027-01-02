import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, Input, OnChanges, OnDestroy, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { DatePipe } from '@angular/common';
import { FormBuilder, FormsModule, ReactiveFormsModule, Validators } from '@angular/forms';
import { RouterModule } from '@angular/router';
import { SafeHtml } from '@angular/platform-browser';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subscription, forkJoin, of } from 'rxjs';

import { ContactDto, ContactInteraction, INTERACTION_CHANNELS, InteractionChannel, InteractionDirection, contactName } from '../../../models/contact.models';
import { ProjectDto, ProjectNote } from '../../../models';
import { ContactService } from '../../../services/contact/contact.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProjectService } from '../../../services/project/project.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { MarkdownService } from '../../../shared/services/markdown.service';
import { DictationService } from '../../../shared/services/dictation.service';
import { CHANNEL_ICONS, SUMMARY_MAX } from '../../contacts/contact-interactions/contact-interactions.component';
import { currentLanguage, toIsoDate } from '../../../shared/locale/app-locale';
import { NOTE_TEMPLATES } from '../project-detail/note-templates';
import { FREE_TEXT_MAX } from '../../../shared/utils/text-limits';

/** A line of the journal: a note written on the opportunity, or an exchange about it with a contact. */
export type JournalEntry = { kind: 'note'; at: string; note: ProjectNote } | { kind: 'exchange'; at: string; exchange: ContactInteraction };

/**
 * The opportunity's history in one place: the notes written on it (in Markdown, from templates) and the exchanges with
 * contacts recorded about it (emails, calls, LinkedIn messages, meetings), newest first. An exchange is recorded here
 * with a contact of the client or its ESN, and changed or deleted on the contact's page.
 */
@Component({
  selector: 'app-project-journal',
  imports: [DatePipe, FormsModule, ReactiveFormsModule, RouterModule, MatButtonModule, MatButtonToggleModule, MatCardModule,
    MatFormFieldModule, MatIconModule, MatInputModule, MatSelectModule, TranslateModule],
  templateUrl: './project-journal.component.html',
  styleUrls: ['./project-journal.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ProjectJournalComponent implements OnChanges, OnDestroy {
  readonly freeTextMax = FREE_TEXT_MAX;
  @Input({ required: true }) project!: ProjectDto;

  private readonly projectService = inject(ProjectService);
  private readonly contactService = inject(ContactService);
  private readonly notificationService = inject(NotificationService);
  private readonly confirmDialog = inject(ConfirmDialogService);
  private readonly markdownService = inject(MarkdownService);
  private readonly translate = inject(TranslateService);

  readonly noteTemplates = NOTE_TEMPLATES;
  readonly channels = INTERACTION_CHANNELS;
  readonly icons = CHANNEL_ICONS;
  readonly summaryMax = SUMMARY_MAX;
  readonly exchangeForm = inject(FormBuilder).nonNullable.group({
    contactId: [null as number | null, Validators.required],
    occurredOn: [toIsoDate(new Date()), Validators.required],
    channel: ['EMAIL' as InteractionChannel],
    direction: ['OUTGOING' as InteractionDirection],
    answered: [null as boolean | null],
    summary: ['', Validators.maxLength(SUMMARY_MAX)]
  });

  notes: ProjectNote[] = [];
  exchanges: ContactInteraction[] = [];
  /** Notes and exchanges, newest first; an exchange, dated by its day, comes before the notes of that day. */
  entries: JournalEntry[] = [];
  /** Filter applied to the timeline: all entries, notes only, or exchanges only. */
  filter: 'all' | 'notes' | 'exchanges' = 'all';
  /** The contacts of the client and its ESN, whom an exchange about the opportunity is with. */
  contacts: ContactDto[] = [];
  newNoteContent = '';
  editingNoteId: number | null = null;
  editingNoteContent = '';
  editingExchangeId: number | null = null;
  /** The opportunity the note and the exchange were being written for. */
  private shownId?: number;
  /** What the dictation is still hearing, shown under the note until it is final. */
  hearing = '';
  private readonly dictation = inject(DictationService);
  private readonly changes = inject(ChangeDetectorRef);
  readonly canDictate = this.dictation.supported();
  isSavingNote = false;
  selectedNoteTemplate = '';
  recording = false;
  isSavingExchange = false;
  today = toIsoDate(new Date());

  get filteredEntries(): JournalEntry[] {
    if (this.filter === 'notes') {
      return this.entries.filter(entry => entry.kind === 'note');
    }
    if (this.filter === 'exchanges') {
      return this.entries.filter(entry => entry.kind === 'exchange');
    }
    return this.entries;
  }

  /** The currently chosen contact in the exchange form, when they asked not to be contacted. */
  get selectedContactDnc(): ContactDto | undefined {
    const id = this.exchangeForm.controls.contactId.value;
    if (id === null) {
      return undefined;
    }
    const contact = this.contacts.find(c => c.id === id);
    return contact?.doNotContact ? contact : undefined;
  }

  private readonly destroyRef = inject(DestroyRef);
  private notesSub?: Subscription;
  private exchangesSub?: Subscription;
  private contactsSub?: Subscription;

  ngOnChanges(): void {
    // Another opportunity shown (the page reused for it): what was being written belonged to the one before, and its
    // contacts too, so neither is saved with this one.
    if (this.shownId !== undefined && this.project.id !== this.shownId) {
      this.dictation.stop();
      this.newNoteContent = '';
      this.editingNoteId = null;
      this.editingNoteContent = '';
      this.editingExchangeId = null;
      this.recording = false;
      this.notes = [];
      this.exchanges = [];
      this.entries = [];
      this.contacts = [];
    }
    this.shownId = this.project.id;
    this.loadNotes();
    this.loadExchanges();
    this.contactsSub?.unsubscribe();
    const companies = [this.project.clientId, this.project.middlemanId].filter((id): id is number => !!id);
    this.contactsSub = forkJoin(companies.length ? companies.map(id => this.contactService.getByClientId(id)) : [of([] as ContactDto[])])
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: lists => this.contacts = lists.flat().sort((a, b) => this.nameOf(a).localeCompare(this.nameOf(b))),
        error: () => this.contacts = []
      });
  }


  readonly nameOf = contactName;

  /** Renders note content written in Markdown as safe, bindable HTML. */
  renderMarkdown(text: string): SafeHtml {
    return this.markdownService.render(text);
  }

  /** Inserts the selected note template, after any text already typed, then clears the template selection. */
  applyNoteTemplate(templateId: string): void {
    if (!templateId) { return; }
    const body = this.translate.instant(`projects.notes.templates.${templateId}.body`) as string;
    this.newNoteContent = this.newNoteContent.trim() ? `${this.newNoteContent.trimEnd()}\n\n${body}` : body;
    this.selectedNoteTemplate = '';
  }

  ngOnDestroy(): void {
    this.dictation.stop();
  }

  get dictating(): boolean {
    return this.dictation.listening();
  }

  /** Starts or stops dictating into the note, in the interface language; the words heard are added to it. */
  toggleDictation(): void {
    if (this.dictation.listening()) {
      this.dictation.stop();
      return;
    }
    this.dictation.start(currentLanguage(this.translate), {
      final: text => {
        if (text) {
          this.newNoteContent = this.newNoteContent.trim() ? `${this.newNoteContent.trimEnd()} ${text}` : text;
          this.changes.markForCheck();
        }
      },
      interim: text => {
        this.hearing = text;
        this.changes.markForCheck();
      },
      ended: error => {
        this.hearing = '';
        this.changes.markForCheck();
        if (error === 'not-allowed' || error === 'service-not-allowed') {
          this.notificationService.error('projects.notes.dictationDenied');
        } else if (error && error !== 'no-speech' && error !== 'aborted') {
          this.notificationService.error('projects.notes.dictationFailed');
        }
      }
    });
  }

  addNote(): void {
    const content = this.newNoteContent.trim();
    if (!content || this.isSavingNote) { return; }
    this.isSavingNote = true;
    this.projectService.addProjectNote(this.project.id!, content).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: note => {
        this.notes = [note, ...this.notes];
        this.refreshEntries();
        this.newNoteContent = '';
        this.isSavingNote = false;
      },
      error: () => {
        this.notificationService.error('projects.notes.saveError');
        this.isSavingNote = false;
      }
    });
  }

  startEditNote(note: ProjectNote): void {
    this.editingNoteId = note.id;
    this.editingNoteContent = note.content;
  }

  cancelEditNote(): void {
    this.editingNoteId = null;
    this.editingNoteContent = '';
  }

  saveEditNote(note: ProjectNote): void {
    const content = this.editingNoteContent.trim();
    if (!content || this.isSavingNote) {
      return;
    }
    this.isSavingNote = true;
    const req$ = note.version !== undefined
      ? this.projectService.updateProjectNote(this.project.id!, note.id, content, note.version)
      : this.projectService.updateProjectNote(this.project.id!, note.id, content);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: updated => {
        this.notes = this.notes.map(item => item.id === updated.id ? updated : item);
        this.refreshEntries();
        this.editingNoteId = null;
        this.editingNoteContent = '';
        this.isSavingNote = false;
      },
      error: (error: unknown) => {
        this.isSavingNote = false;
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.cancelEditNote();
          this.notificationService.error('errors.recordChangedMeanwhile');
          this.loadNotes();
          return;
        }
        this.notificationService.error('projects.notes.saveError');
      }
    });
  }

  readonly deletingNoteIds = new Set<number>();
  readonly deletingExchangeIds = new Set<number>();
  private editingExchangeVersion: number | undefined;

  deleteNote(noteId: number): void {
    const projectId = this.project.id!;
    if (this.deletingNoteIds.has(noteId)) {
      return;
    }
    this.confirmDialog.confirm({ messageKey: 'projects.notes.deleteConfirm', danger: true })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(confirmed => {
      if (!confirmed || this.deletingNoteIds.has(noteId)) { return; }
      this.deletingNoteIds.add(noteId);
      this.projectService.deleteProjectNote(projectId, noteId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.deletingNoteIds.delete(noteId);
          this.notes = this.notes.filter(note => note.id !== noteId);
          if (this.editingNoteId === noteId) {
            this.cancelEditNote();
          }
          this.refreshEntries();
        },
        error: () => {
          this.deletingNoteIds.delete(noteId);
          this.notificationService.error('projects.notes.deleteError');
        }
      });
    });
  }

  startRecording(): void {
    this.today = toIsoDate(new Date());
    this.editingExchangeId = null;
    this.editingExchangeVersion = undefined;
    const defaultContact = this.contacts.length === 1 && !this.contacts[0].doNotContact ? this.contacts[0].id! : null;
    this.exchangeForm.reset({ contactId: defaultContact, occurredOn: this.today,
      channel: 'EMAIL', direction: 'OUTGOING', answered: null, summary: '' });
    this.exchangeForm.controls.contactId.enable();
    this.recording = true;
  }

  startEditExchange(exchange: ContactInteraction): void {
    if (!exchange.id || !exchange.contactId) {
      return;
    }
    this.today = toIsoDate(new Date());
    this.editingExchangeId = exchange.id;
    this.editingExchangeVersion = exchange.version;
    this.exchangeForm.reset({
      contactId: exchange.contactId,
      occurredOn: exchange.occurredOn,
      channel: exchange.channel,
      direction: exchange.direction,
      answered: exchange.replied ?? null,
      summary: exchange.summary ?? ''
    });
    this.exchangeForm.controls.contactId.disable();
    this.recording = true;
  }

  cancelExchange(): void {
    this.recording = false;
    this.editingExchangeId = null;
    this.editingExchangeVersion = undefined;
    this.exchangeForm.controls.contactId.enable();
  }

  recordExchange(): void {
    const { contactId, occurredOn, channel, direction, answered, summary } = this.exchangeForm.getRawValue();
    if (contactId === null || this.exchangeForm.invalid || this.isSavingExchange) {
      this.exchangeForm.markAllAsTouched();
      return;
    }
    this.isSavingExchange = true;
    const payload: ContactInteraction = {
      occurredOn, channel, direction, replied: direction === 'OUTGOING' ? answered : null, summary: summary.trim() || null,
      projectId: this.project.id,
      ...(this.editingExchangeId !== null && this.editingExchangeVersion !== undefined ? { version: this.editingExchangeVersion } : {})
    };
    const request = this.editingExchangeId !== null
      ? this.contactService.updateInteraction(contactId, this.editingExchangeId, payload)
      : this.contactService.addInteraction(contactId, payload);
    request.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.isSavingExchange = false;
        this.cancelExchange();
        this.loadExchanges();
      },
      error: (err: HttpErrorResponse) => {
        this.isSavingExchange = false;
        if (err?.status === 409) {
          this.notificationService.error('errors.recordChangedMeanwhile');
          this.cancelExchange();
          this.loadExchanges();
        } else {
          this.notificationService.error('contacts.interactions.saveError');
        }
      }
    });
  }

  deleteExchange(exchange: ContactInteraction): void {
    if (!exchange.id || !exchange.contactId || this.deletingExchangeIds.has(exchange.id)) {
      return;
    }
    this.confirmDialog.confirm({ messageKey: 'contacts.interactions.confirmDelete', danger: true })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(confirmed => {
      if (!confirmed || !exchange.id || this.deletingExchangeIds.has(exchange.id)) {
        return;
      }
      this.deletingExchangeIds.add(exchange.id);
      this.contactService.deleteInteraction(exchange.contactId!, exchange.id!).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.deletingExchangeIds.delete(exchange.id!);
          this.exchanges = this.exchanges.filter(item => item.id !== exchange.id);
          if (this.editingExchangeId === exchange.id) {
            this.cancelExchange();
          }
          this.refreshEntries();
        },
        error: () => {
          this.deletingExchangeIds.delete(exchange.id!);
          this.notificationService.error('contacts.interactions.deleteError');
        }
      });
    });
  }

  private loadNotes(): void {
    this.notesSub?.unsubscribe();
    this.notesSub = this.projectService.getProjectNotes(this.project.id!).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: notes => {
        this.notes = notes;
        this.refreshEntries();
      },
      error: () => this.notificationService.error('projects.notes.loadError')
    });
  }

  private loadExchanges(): void {
    this.exchangesSub?.unsubscribe();
    this.exchangesSub = this.contactService.getProjectInteractions(this.project.id!).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: exchanges => {
        this.exchanges = exchanges;
        this.refreshEntries();
      },
      error: () => this.notificationService.error('projects.journal.exchangesError')
    });
  }

  private refreshEntries(): void {
    this.entries = [
      ...this.notes.map(note => ({ kind: 'note' as const, at: note.createdAt, note })),
      ...this.exchanges.map(exchange => ({ kind: 'exchange' as const, at: `${exchange.occurredOn}T23:59:59`, exchange }))
    ].sort((a, b) => b.at.localeCompare(a.at));
  }
}
