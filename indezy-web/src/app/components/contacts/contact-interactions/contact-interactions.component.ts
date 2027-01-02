import { ChangeDetectionStrategy, Component, DestroyRef, EventEmitter, Input, OnChanges, Output, SimpleChanges, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { DatePipe } from '@angular/common';
import { RouterModule } from '@angular/router';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Subscription } from 'rxjs';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatMenuModule } from '@angular/material/menu';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule } from '@ngx-translate/core';

import {
  ContactInteraction, ContactInteractions, INTERACTION_CHANNELS, InteractionChannel, InteractionDirection, ReplyKind
} from '../../../models/contact.models';
import { ProjectDto } from '../../../models/project.models';
import { AuthService } from '../../../services/auth/auth.service';
import { ContactService } from '../../../services/contact/contact.service';
import { ProjectService } from '../../../services/project/project.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { toIsoDate } from '../../../shared/locale/app-locale';

export const SUMMARY_MAX = 500;
export const CHANNEL_ICONS: Record<InteractionChannel, string> = {
  EMAIL: 'email',
  PHONE: 'call',
  LINKEDIN: 'work',
  MEETING: 'groups',
  OTHER: 'chat'
};
type Answer = 'WAITING' | 'ANSWERED' | 'UNANSWERED';

/**
 * The exchanges kept with a contact (messages, calls, meetings), newest first, with when it was last contacted, how
 * often it answers and the channel it answers on most. Exchanges are recorded, changed and deleted here.
 */
@Component({
  selector: 'app-contact-interactions',
  imports: [DatePipe, RouterModule, ReactiveFormsModule, MatButtonModule, MatButtonToggleModule, MatCardModule, MatFormFieldModule,
    MatIconModule, MatInputModule, MatMenuModule, MatSelectModule, TranslateModule],
  templateUrl: './contact-interactions.component.html',
  styleUrls: ['./contact-interactions.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ContactInteractionsComponent implements OnChanges {
  @Input({ required: true }) contactId!: number;
  /** Whether the contact is now not to be contacted, once an answer's sort changed it. */
  @Output() readonly doNotContactChanged = new EventEmitter<boolean>();

  private readonly contactService = inject(ContactService);
  private readonly notificationService = inject(NotificationService);
  private readonly confirmDialog = inject(ConfirmDialogService);
  private readonly projectService = inject(ProjectService);
  private readonly authService = inject(AuthService);

  readonly channels = INTERACTION_CHANNELS;
  readonly icons = CHANNEL_ICONS;
  readonly replyKinds: ReplyKind[] = ['INTERESTED', 'NOT_NOW', 'NO_NEED', 'DO_NOT_CONTACT', 'OTHER'];
  readonly summaryMax = SUMMARY_MAX;
  readonly form = inject(FormBuilder).nonNullable.group({
    occurredOn: [toIsoDate(new Date()), Validators.required],
    channel: ['EMAIL' as InteractionChannel, Validators.required],
    direction: ['OUTGOING' as InteractionDirection, Validators.required],
    answer: ['WAITING' as Answer],
    summary: ['', Validators.maxLength(SUMMARY_MAX)],
    projectId: [null as number | null]
  });

  /** The workspace's opportunities in the pipeline, which an exchange may be about, by role. */
  projects: ProjectDto[] = [];

  history?: ContactInteractions;
  formOpen = false;
  /** The record the form was opened for. */
  private shownId?: number;
  editingId: number | null = null;
  saving = false;
  today = toIsoDate(new Date());

  ngOnChanges(changes?: SimpleChanges): void {
    if (changes && !changes['contactId']) {
      return;
    }
    // Another record shown (the page reused for it): what was being written belonged to the one before.
    if (this.shownId !== undefined && this.contactId !== this.shownId) {
      this.formOpen = false;
    }
    this.shownId = this.contactId;
    this.load();
    const freelanceId = this.authService.getUser()?.id;
    if (freelanceId && !this.projects.length) {
      this.projectsSub?.unsubscribe();
      this.projectsSub = this.projectService.getByFreelanceId(freelanceId, true).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: projects => this.projects = projects.filter(project => !project.archivedAt)
          .sort((a, b) => a.role.localeCompare(b.role)),
        // The opportunity is optional: exchanges are recorded without one.
        error: () => this.projects = []
      });
    }
  }

  get outgoing(): boolean {
    return this.form.controls.direction.value === 'OUTGOING';
  }

  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;
  private projectsSub?: Subscription;
  private editingVersion: number | undefined;
  readonly busyInteractionIds = new Set<number>();

  startAdd(): void {
    this.today = toIsoDate(new Date());
    this.editingId = null;
    this.editingVersion = undefined;
    this.form.reset({ occurredOn: this.today, channel: 'EMAIL', direction: 'OUTGOING', answer: 'WAITING', summary: '', projectId: null });
    this.formOpen = true;
  }

  startEdit(interaction: ContactInteraction): void {
    this.today = toIsoDate(new Date());
    this.editingId = interaction.id ?? null;
    this.editingVersion = interaction.version;
    this.form.reset({
      occurredOn: interaction.occurredOn,
      channel: interaction.channel,
      direction: interaction.direction,
      answer: interaction.replied === true ? 'ANSWERED' : interaction.replied === false ? 'UNANSWERED' : 'WAITING',
      summary: interaction.summary ?? '',
      projectId: interaction.projectId ?? null
    });
    this.formOpen = true;
  }

  cancel(): void {
    this.formOpen = false;
    this.editingId = null;
    this.editingVersion = undefined;
  }

  save(): void {
    if (this.form.invalid || this.saving) {
      this.form.markAllAsTouched();
      return;
    }
    const { occurredOn, channel, direction, answer, summary, projectId } = this.form.getRawValue();
    const interaction: ContactInteraction = {
      occurredOn, channel, direction,
      replied: direction === 'OUTGOING' && answer !== 'WAITING' ? answer === 'ANSWERED' : null,
      summary: summary.trim() || null,
      projectId,
      ...(this.editingId !== null && this.editingVersion !== undefined ? { version: this.editingVersion } : {})
    };
    const request = this.editingId === null
      ? this.contactService.addInteraction(this.contactId, interaction)
      : this.contactService.updateInteraction(this.contactId, this.editingId, interaction);
    this.saving = true;
    request.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.saving = false;
        this.cancel();
        this.notificationService.success('contacts.interactions.saved');
        this.load();
      },
      error: (err: HttpErrorResponse) => {
        this.saving = false;
        if (err?.status === 409) {
          this.notificationService.error('errors.recordChangedMeanwhile');
          this.cancel();
          this.load();
        } else {
          this.notificationService.error('contacts.interactions.saveError');
        }
      }
    });
  }

  remove(interaction: ContactInteraction): void {
    if (interaction.id === undefined || this.busyInteractionIds.has(interaction.id)) {
      return;
    }
    this.confirmDialog.confirm({ messageKey: 'contacts.interactions.confirmDelete', danger: true })
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || interaction.id === undefined || this.busyInteractionIds.has(interaction.id)) {
        return;
      }
      this.busyInteractionIds.add(interaction.id);
      this.contactService.deleteInteraction(this.contactId, interaction.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.busyInteractionIds.delete(interaction.id!);
          if (this.editingId === interaction.id) {
            this.cancel();
          }
          this.load();
        },
        error: () => {
          this.busyInteractionIds.delete(interaction.id!);
          this.notificationService.error('contacts.interactions.deleteError');
        }
      });
    });
  }

  /**
   * Sorts an answer received as the freelancer says, the AI having maybe got it wrong: a "not now" one written back to
   * three months later unless a day is given; "do not contact" marks the contact so, and sorting it otherwise unmarks it.
   */
  sortAnswer(interaction: ContactInteraction, kind: ReplyKind, writeBackOn: string | null = null): void {
    if (interaction.id === undefined || this.busyInteractionIds.has(interaction.id)) {
      return;
    }
    const before = interaction.replyKind;
    this.busyInteractionIds.add(interaction.id);
    const req$ = interaction.version !== undefined
      ? this.contactService.sortAnswer(this.contactId, interaction.id, kind, writeBackOn, interaction.version)
      : this.contactService.sortAnswer(this.contactId, interaction.id, kind, writeBackOn);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: sorted => {
        this.busyInteractionIds.delete(interaction.id!);
        if (this.history) {
          this.history = { ...this.history, interactions: this.history.interactions.map(kept => kept.id === sorted.id ? sorted : kept) };
        }
        if (kind === 'DO_NOT_CONTACT' || before === 'DO_NOT_CONTACT') {
          this.doNotContactChanged.emit(kind === 'DO_NOT_CONTACT');
        }
        this.notificationService.success('contacts.interactions.sorted');
      },
      error: (err: unknown) => {
        this.busyInteractionIds.delete(interaction.id!);
        if ((err as { status?: number })?.status === 409) {
          this.notificationService.error('errors.recordChangedMeanwhile');
          this.load();
        } else {
          this.notificationService.error('contacts.interactions.sortError');
        }
      }
    });
  }

  /**
   * The day to write back to a "not now" answer, as picked: from today on, which also skips the years a date field
   * passes through while one is typed (0002, 0020, 0202...).
   */
  writeBack(interaction: ContactInteraction, event: Event): void {
    const day = (event.target as HTMLInputElement).value;
    if (day && day >= toIsoDate(new Date())) {
      this.sortAnswer(interaction, 'NOT_NOW', day);
    }
  }

  private load(): void {
    this.loadSub?.unsubscribe();
    this.loadSub = this.contactService.getInteractions(this.contactId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: history => this.history = history,
      error: () => this.notificationService.error('contacts.interactions.loadError')
    });
  }
}
