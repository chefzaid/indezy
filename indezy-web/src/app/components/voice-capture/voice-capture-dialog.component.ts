import { ChangeDetectionStrategy, Component, DestroyRef, NgZone, OnDestroy, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subscription } from 'rxjs';
import { currentLanguage } from '../../shared/locale/app-locale';
import { askBeforeClosing } from '../../shared/guards/ask-before-closing';
import { InteractionChannel, InteractionDirection, ProjectStatus, VoiceParseResponse } from '../../models';
import { NotificationService } from '../../services/notification/notification.service';
import { VoiceCaptureService } from '../../services/voice-capture/voice-capture.service';
import {
  SpeechRecognitionLike,
  buildVoiceCommitPayload,
  isVoiceSpeechSupported,
  startVoiceDictation
} from './voice-capture-dictation.helper';

@Component({
  selector: 'app-voice-capture-dialog',
  standalone: true,
  imports: [
    FormsModule, MatButtonModule, MatCheckboxModule, MatDialogModule, MatFormFieldModule,
    MatIconModule, MatInputModule, MatProgressSpinnerModule, MatSelectModule, TranslateModule
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './voice-capture-dialog.component.html',
  styleUrls: ['./voice-capture-dialog.component.scss']
})
export class VoiceCaptureDialogComponent implements OnDestroy {
  private readonly service = inject(VoiceCaptureService);
  private readonly notifications = inject(NotificationService);
  private readonly translate = inject(TranslateService);
  private readonly zone = inject(NgZone);
  private readonly dialogRef = inject(MatDialogRef<VoiceCaptureDialogComponent>);
  private readonly destroyRef = inject(DestroyRef);

  private recognition: SpeechRecognitionLike | null = null;
  private parseSub?: Subscription;
  readonly speechSupported = isVoiceSpeechSupported();

  readonly listening = signal(false);
  readonly parsing = signal(false);
  readonly saving = signal(false);
  readonly transcript = signal('');
  readonly proposal = signal<VoiceParseResponse | null>(null);

  readonly existingClientId = signal<number | null>(null);
  readonly companyName = signal('');
  readonly companyCity = signal('');
  readonly companyIsFinal = signal(false);

  readonly existingContactId = signal<number | null>(null);
  readonly firstName = signal('');
  readonly lastName = signal('');
  readonly jobTitle = signal('');
  readonly email = signal('');
  readonly phone = signal('');

  readonly includeProject = signal(false);
  readonly role = signal('');
  readonly dailyRate = signal<number | null>(null);
  readonly remoteDays = signal<number | null>(null);
  readonly status = signal<ProjectStatus>(ProjectStatus.CONTACT);
  readonly statusOptions: ProjectStatus[] = [
    ProjectStatus.CONTACT,
    ProjectStatus.INTERVIEW,
    ProjectStatus.OFFER,
    ProjectStatus.WON
  ];

  readonly channel = signal<InteractionChannel>('PHONE');
  readonly channelOptions: InteractionChannel[] = ['PHONE', 'MEETING', 'EMAIL', 'LINKEDIN', 'OTHER'];
  readonly direction = signal<InteractionDirection>('INCOMING');
  readonly summary = signal('');
  readonly nextActionOn = signal('');
  readonly nextActionLabel = signal('');

  constructor() {
    askBeforeClosing(this.dialogRef, () => !this.saving() && (this.transcript().trim().length > 0 || this.proposal() !== null));
  }

  toggleDictation(): void {
    if (this.listening()) {
      this.stopDictation();
      return;
    }
    const lang = currentLanguage(this.translate) === 'en' ? 'en-US' : 'fr-FR';
    this.recognition = startVoiceDictation(lang, this.zone, {
      getTranscript: () => this.transcript(),
      setTranscript: value => this.transcript.set(value),
      setListening: value => this.listening.set(value)
    });
  }

  private stopDictation(): void {
    this.recognition?.stop();
    this.listening.set(false);
  }

  parse(): void {
    this.stopDictation();
    const text = this.transcript().trim();
    if (!text || this.parsing()) {
      return;
    }
    this.parseSub?.unsubscribe();
    this.parsing.set(true);
    this.parseSub = this.service.parseNote(text).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: res => {
        this.proposal.set(res);
        this.existingClientId.set(res.client.matchedClientId);
        this.companyName.set(res.client.companyName ?? '');
        this.companyCity.set(res.client.city ?? '');
        this.companyIsFinal.set(Boolean(res.client.isFinal));

        this.existingContactId.set(res.contact.matchedContactId);
        this.firstName.set(res.contact.firstName ?? '');
        this.lastName.set(res.contact.lastName ?? '');
        this.jobTitle.set(res.contact.jobTitle ?? '');
        this.email.set(res.contact.email ?? '');
        this.phone.set(res.contact.phone ?? '');

        this.includeProject.set(res.project.enabled);
        this.role.set(res.project.role ?? '');
        this.dailyRate.set(res.project.dailyRate);
        this.remoteDays.set(res.project.remoteDaysPerMonth);
        this.status.set(res.project.status ?? ProjectStatus.CONTACT);

        this.channel.set(res.interaction.channel ?? 'PHONE');
        this.direction.set(res.interaction.direction ?? 'INCOMING');
        this.summary.set(res.interaction.summary ?? text);
        this.nextActionOn.set(res.interaction.nextActionOn ?? '');
        this.nextActionLabel.set(res.interaction.nextActionLabel ?? '');
        this.parsing.set(false);
      },
      error: () => {
        this.parsing.set(false);
        this.notifications.error('voiceCapture.parseError');
      }
    });
  }

  commit(): void {
    if (this.saving()) {
      return;
    }
    this.saving.set(true);
    const req = buildVoiceCommitPayload({
      existingClientId: this.existingClientId(),
      companyName: this.companyName(),
      companyCity: this.companyCity(),
      companyIsFinal: this.companyIsFinal(),
      existingContactId: this.existingContactId(),
      firstName: this.firstName(),
      lastName: this.lastName(),
      jobTitle: this.jobTitle(),
      email: this.email(),
      phone: this.phone(),
      includeProject: this.includeProject(),
      role: this.role(),
      dailyRate: this.dailyRate(),
      remoteDays: this.remoteDays(),
      status: this.status(),
      channel: this.channel(),
      direction: this.direction(),
      summary: this.summary(),
      nextActionOn: this.nextActionOn(),
      nextActionLabel: this.nextActionLabel(),
      proposal: this.proposal()
    });
    const projectVersion = this.proposal()?.project.matchedProjectVersion ?? undefined;
    const commit$ = projectVersion !== undefined ? this.service.commit(req, projectVersion) : this.service.commit(req);
    commit$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: res => {
        this.saving.set(false);
        this.notifications.success('voiceCapture.saved');
        this.dialogRef.close(res);
      },
      error: (error: unknown) => {
        this.saving.set(false);
        const status = (error as { status?: number } | null)?.status;
        if (status === 409) {
          this.notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe(() => this.parse());
          return;
        }
        this.notifications.error('voiceCapture.saveError');
      }
    });
  }

  ngOnDestroy(): void {
    this.stopDictation();
  }
}
