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
import { currentLanguage } from '../../shared/locale/app-locale';
import { askBeforeClosing } from '../../shared/guards/ask-before-closing';
import { InteractionChannel, InteractionDirection, ProjectStatus, VoiceCommitRequest, VoiceParseResponse } from '../../models';
import { NotificationService } from '../../services/notification/notification.service';
import { VoiceCaptureService } from '../../services/voice-capture/voice-capture.service';

interface SpeechRecognitionAlternativeLike {
  transcript: string;
}

interface SpeechRecognitionResultLike {
  0: SpeechRecognitionAlternativeLike;
}

interface SpeechRecognitionEventLike {
  resultIndex?: number;
  results: ArrayLike<SpeechRecognitionResultLike>;
}

interface SpeechRecognitionLike {
  lang: string;
  continuous: boolean;
  interimResults: boolean;
  onresult: ((ev: SpeechRecognitionEventLike) => void) | null;
  onerror: (() => void) | null;
  onend: (() => void) | null;
  start(): void;
  stop(): void;
}

type SpeechRecognitionCtor = new () => SpeechRecognitionLike;

@Component({
  selector: 'app-voice-capture-dialog',
  standalone: true,
  imports: [
    FormsModule, MatButtonModule, MatCheckboxModule, MatDialogModule, MatFormFieldModule,
    MatIconModule, MatInputModule, MatProgressSpinnerModule, MatSelectModule, TranslateModule
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title class="vc-title">
      <mat-icon aria-hidden="true">mic</mat-icon>
      {{ 'voiceCapture.title' | translate }}
    </h2>
    <mat-dialog-content class="vc-body">
      <p class="vc-hint">{{ 'voiceCapture.hint' | translate }}</p>

      <div class="vc-controls">
        @if (speechSupported) {
          <button mat-raised-button [color]="listening() ? 'warn' : 'primary'" type="button"
            [attr.aria-pressed]="listening()"
            (click)="toggleDictation()" data-vc-mic>
            <mat-icon>{{ listening() ? 'stop' : 'mic' }}</mat-icon>
            {{ (listening() ? 'voiceCapture.stopDictation' : 'voiceCapture.startDictation') | translate }}
          </button>
        } @else {
          <span class="vc-unsupported">{{ 'voiceCapture.manualFallback' | translate }}</span>
        }
        <button mat-stroked-button color="primary" type="button"
          [disabled]="!transcript().trim() || parsing()" (click)="parse()" data-vc-parse>
          <mat-icon>auto_awesome</mat-icon>
          {{ 'voiceCapture.parse' | translate }}
        </button>
      </div>

      <mat-form-field appearance="outline" class="full-w">
        <mat-label>{{ 'voiceCapture.transcriptLabel' | translate }}</mat-label>
        <textarea matInput rows="4" maxlength="3000" [ngModel]="transcript()"
          (ngModelChange)="transcript.set($event)" [placeholder]="'voiceCapture.placeholder' | translate"
          data-vc-transcript></textarea>
      </mat-form-field>

      @if (parsing()) {
        <div class="vc-loading"><mat-spinner diameter="28" [attr.aria-label]="'common.loading' | translate"></mat-spinner></div>
      }

      @if (proposal(); as prop) {
        <div class="vc-cards" data-vc-proposal>
          <section class="vc-card">
            <h3>{{ 'voiceCapture.clientCard' | translate }}</h3>
            @if (prop.client.candidates.length > 0) {
              <mat-form-field appearance="outline" class="full-w">
                <mat-label>{{ 'voiceCapture.linkExistingClient' | translate }}</mat-label>
                <mat-select [ngModel]="existingClientId()" (ngModelChange)="existingClientId.set($event)">
                  <mat-option [value]="null">{{ 'voiceCapture.createNew' | translate }}</mat-option>
                  @for (c of prop.client.candidates; track c.id) {
                    <mat-option [value]="c.id">{{ c.label }} {{ c.subtitle ? '(' + c.subtitle + ')' : '' }}</mat-option>
                  }
                </mat-select>
              </mat-form-field>
            }
            @if (existingClientId() === null) {
              <div class="vc-row">
                <mat-form-field appearance="outline">
                  <mat-label>{{ 'clients.companyName' | translate }}</mat-label>
                  <input matInput autocomplete="organization" maxlength="120" [ngModel]="companyName()"
                    (ngModelChange)="companyName.set($event)">
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>{{ 'clients.city' | translate }}</mat-label>
                  <input matInput autocomplete="address-level2" maxlength="100" [ngModel]="companyCity()"
                    (ngModelChange)="companyCity.set($event)">
                </mat-form-field>
              </div>
              <mat-checkbox [ngModel]="companyIsFinal()" (ngModelChange)="companyIsFinal.set($event)">
                {{ 'voiceCapture.directClient' | translate }}
              </mat-checkbox>
            }
          </section>

          <section class="vc-card">
            <h3>{{ 'voiceCapture.contactCard' | translate }}</h3>
            @if (prop.contact.candidates.length > 0) {
              <mat-form-field appearance="outline" class="full-w">
                <mat-label>{{ 'voiceCapture.linkExistingContact' | translate }}</mat-label>
                <mat-select [ngModel]="existingContactId()" (ngModelChange)="existingContactId.set($event)">
                  <mat-option [value]="null">{{ 'voiceCapture.createNew' | translate }}</mat-option>
                  @for (c of prop.contact.candidates; track c.id) {
                    <mat-option [value]="c.id">{{ c.label }} {{ c.subtitle ? '· ' + c.subtitle : '' }}</mat-option>
                  }
                </mat-select>
              </mat-form-field>
            }
            @if (existingContactId() === null) {
              <div class="vc-row">
                <mat-form-field appearance="outline">
                  <mat-label>{{ 'contacts.firstName' | translate }}</mat-label>
                  <input matInput autocomplete="given-name" maxlength="80" [ngModel]="firstName()"
                    (ngModelChange)="firstName.set($event)">
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>{{ 'contacts.lastName' | translate }}</mat-label>
                  <input matInput autocomplete="family-name" maxlength="80" [ngModel]="lastName()"
                    (ngModelChange)="lastName.set($event)">
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>{{ 'contacts.email' | translate }}</mat-label>
                  <input matInput type="email" autocomplete="email" maxlength="150" [ngModel]="email()"
                    (ngModelChange)="email.set($event)">
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>{{ 'contacts.phone' | translate }}</mat-label>
                  <input matInput type="tel" autocomplete="tel" maxlength="40" [ngModel]="phone()"
                    (ngModelChange)="phone.set($event)">
                </mat-form-field>
              </div>
            }
          </section>

          <section class="vc-card">
            <mat-checkbox [ngModel]="includeProject()" (ngModelChange)="includeProject.set($event)">
              <strong>{{ 'voiceCapture.opportunityCard' | translate }}</strong>
            </mat-checkbox>
            @if (includeProject()) {
              <div class="vc-row">
                <mat-form-field appearance="outline">
                  <mat-label>{{ 'projects.form.role' | translate }}</mat-label>
                  <input matInput autocomplete="off" maxlength="150" [ngModel]="role()" (ngModelChange)="role.set($event)">
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>{{ 'projects.dailyRate' | translate }}</mat-label>
                  <input matInput type="number" min="0" [ngModel]="dailyRate()" (ngModelChange)="dailyRate.set($event)">
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>{{ 'voiceCapture.remoteDays' | translate }}</mat-label>
                  <input matInput type="number" min="0" max="20" [ngModel]="remoteDays()" (ngModelChange)="remoteDays.set($event)">
                </mat-form-field>
                <mat-form-field appearance="outline">
                  <mat-label>{{ 'projects.form.status' | translate }}</mat-label>
                  <mat-select [ngModel]="status()" (ngModelChange)="status.set($event)" data-vc-status>
                    @for (st of statusOptions; track st) {
                      <mat-option [value]="st">{{ 'projects.statuses.' + st | translate }}</mat-option>
                    }
                  </mat-select>
                </mat-form-field>
              </div>
            }
          </section>

          <section class="vc-card">
            <h3>{{ 'voiceCapture.interactionCard' | translate }}</h3>
            <div class="vc-row">
              <mat-form-field appearance="outline">
                <mat-label>{{ 'voiceCapture.channel' | translate }}</mat-label>
                <mat-select [ngModel]="channel()" (ngModelChange)="channel.set($event)">
                  @for (ch of channelOptions; track ch) {
                    <mat-option [value]="ch">{{ 'contacts.interactions.channels.' + ch | translate }}</mat-option>
                  }
                </mat-select>
              </mat-form-field>
              <mat-form-field appearance="outline">
                <mat-label>{{ 'voiceCapture.nextActionOn' | translate }}</mat-label>
                <input matInput type="date" [ngModel]="nextActionOn()" (ngModelChange)="nextActionOn.set($event)">
              </mat-form-field>
            </div>
            <mat-form-field appearance="outline" class="full-w">
              <mat-label>{{ 'voiceCapture.summary' | translate }}</mat-label>
              <textarea matInput rows="2" maxlength="500" [ngModel]="summary()" (ngModelChange)="summary.set($event)"></textarea>
            </mat-form-field>
          </section>
        </div>
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button mat-dialog-close>{{ 'common.close' | translate }}</button>
      @if (proposal()) {
        <button mat-raised-button color="primary" [disabled]="saving()" (click)="commit()" data-vc-save>
          <mat-icon>check</mat-icon>
          {{ 'voiceCapture.saveToCrm' | translate }}
        </button>
      }
    </mat-dialog-actions>
  `,
  styles: `
    .vc-title { display: flex; align-items: center; gap: 8px; }
    .vc-body { display: flex; flex-direction: column; gap: 12px; min-width: min(620px, 85vw); }
    .vc-hint { margin: 0; font-size: .875rem; color: var(--app-text-muted); }
    .vc-controls { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; }
    .vc-unsupported { font-size: .8125rem; color: var(--app-text-muted); }
    .full-w { width: 100%; }
    .vc-loading { display: flex; justify-content: center; padding: 12px; }
    .vc-cards { display: flex; flex-direction: column; gap: 12px; }
    .vc-card { border: 1px solid var(--app-border); border-radius: 10px; padding: 12px; display: flex; flex-direction: column; gap: 8px; }
    .vc-card h3 { margin: 0; font-size: .9375rem; }
    .vc-row { display: grid; grid-template-columns: repeat(auto-fit, minmax(180px, 1fr)); gap: 10px; }
  `
})
export class VoiceCaptureDialogComponent implements OnDestroy {
  private readonly service = inject(VoiceCaptureService);
  private readonly notifications = inject(NotificationService);
  private readonly translate = inject(TranslateService);
  private readonly zone = inject(NgZone);
  private readonly dialogRef = inject(MatDialogRef<VoiceCaptureDialogComponent>);

  constructor() {
    askBeforeClosing(this.dialogRef, () => !this.saving() && (this.transcript().trim().length > 0 || this.proposal() !== null));
  }

  private recognition: SpeechRecognitionLike | null = null;
  readonly speechSupported = typeof window !== 'undefined'
    && ('SpeechRecognition' in window || 'webkitSpeechRecognition' in window);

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

  toggleDictation(): void {
    if (this.listening()) {
      this.stopDictation();
      return;
    }
    const win = window as unknown as { SpeechRecognition?: SpeechRecognitionCtor; webkitSpeechRecognition?: SpeechRecognitionCtor };
    const Ctor = win.SpeechRecognition ?? win.webkitSpeechRecognition;
    if (!Ctor) { return; }
    const rec = new Ctor();
    rec.lang = currentLanguage(this.translate) === 'en' ? 'en-US' : 'fr-FR';
    rec.continuous = true;
    rec.interimResults = false;
    rec.onresult = (ev): void => {
      const start = Math.max(0, ev.resultIndex ?? 0);
      const parts: string[] = [];
      for (let i = start; i < ev.results.length; i++) {
        const text = ev.results[i]?.[0]?.transcript?.trim();
        if (text) {
          parts.push(text);
        }
      }
      if (!parts.length) {
        return;
      }
      this.zone.run(() => {
        const current = this.transcript().trim();
        const next = (current ? current + ' ' : '') + parts.join(' ');
        this.transcript.set(next.slice(0, 3000));
      });
    };
    rec.onerror = (): void => this.zone.run(() => this.listening.set(false));
    rec.onend = (): void => this.zone.run(() => this.listening.set(false));
    this.recognition = rec;
    this.listening.set(true);
    rec.start();
  }

  private stopDictation(): void {
    this.recognition?.stop();
    this.listening.set(false);
  }

  private readonly destroyRef = inject(DestroyRef);
  private parseSub?: import('rxjs').Subscription;

  parse(): void {
    this.stopDictation();
    const text = this.transcript().trim();
    if (!text || this.parsing()) { return; }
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
    if (this.saving()) { return; }
    this.saving.set(true);
    const req: VoiceCommitRequest = {
      includeClient: this.existingClientId() === null && !!this.companyName().trim(),
      existingClientId: this.existingClientId(),
      companyName: this.companyName().trim() || null,
      companyCity: this.companyCity().trim() || null,
      companyIsFinal: this.companyIsFinal(),
      includeContact: this.existingContactId() === null && !!this.firstName().trim(),
      existingContactId: this.existingContactId(),
      firstName: this.firstName().trim() || null,
      lastName: this.lastName().trim() || null,
      jobTitle: this.jobTitle().trim() || null,
      email: this.email().trim() || null,
      phone: this.phone().trim() || null,
      includeProject: this.includeProject(),
      existingProjectId: this.proposal()?.project.matchedProjectId ?? null,
      role: this.role().trim() || null,
      dailyRate: this.dailyRate(),
      remoteDaysPerMonth: this.remoteDays(),
      workCity: this.companyCity().trim() || this.proposal()?.project.city?.trim() || null,
      startDate: this.proposal()?.project.startDate ?? null,
      status: this.status(),
      logInteraction: true,
      channel: this.channel(),
      direction: this.direction(),
      summary: this.summary().trim() || null,
      nextActionOn: this.nextActionOn().trim() || null,
      nextActionLabel: this.nextActionLabel().trim() || null
    };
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
