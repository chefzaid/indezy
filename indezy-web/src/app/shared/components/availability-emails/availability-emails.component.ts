import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, Injector, Input, OnInit, ProviderToken, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { DatePipe } from '@angular/common';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Observable, concatMap, from, map, of, catchError, switchMap, toArray } from 'rxjs';
import { AvailabilityRecipient, BookingPage, ContactEmailStatus, CvProfile, DocumentLanguage, EmailTemplate, NetworkPost, ProspectionCampaign, ScheduledEmail } from '../../../models';
import { UserProfile } from '../../../models/user-management.models';
import { BookingService } from '../../../services/booking/booking.service';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { AiService } from '../../../services/ai/ai.service';
import { ContactService } from '../../../services/contact/contact.service';
import { EmailTemplateService } from '../../../services/email-template/email-template.service';
import { NetworkService } from '../../../services/network/network.service';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { RouterLink } from '@angular/router';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../services/confirm-dialog.service';
import { CopyService } from '../../services/copy.service';
import { countKey } from '../../utils/count-key';
import { EMAIL_VARIABLES, EmailValues, fillTemplate } from '../../utils/email-template';
import { ProspectionSequencePanelComponent } from './prospection-sequence-panel.component';

/**
 * Tells the ESN contacts of an availability (see docs/features.md#emails-sent-from-indezy): the contacts of the ESNs the
 * workspace had an opportunity with or heard from, or that posted missions for the profile in the feed in the last 60
 * days, then those of the other ESNs (`related` false, listed last), not those in touch in the last six weeks nor those who asked not to be contacted, those who answered most first
 * then those posting most, none ticked at first; one email each from Indezy, `{{firstName}}`, `{{company}}` and `{{mission}}` replaced by theirs (or a message written for one contact), with the dossier de compétences attached unless unticked, each recorded in their exchanges.
 */
/** Contacts this many campaigns wrote to without an answer are not ticked again by **Prospect again**. */
export const SILENT_LIMIT = 2;

/** At most this many contacts' closest CV profiles are asked for at once. */
const TARGETS_AT_ONCE = 100;

/** At most this many network members' missions are listed. */
const MEMBER_MISSIONS = 5;

@Component({
  selector: 'app-availability-emails',
  imports: [RouterLink, FormsModule, MatButtonModule, MatCheckboxModule, MatFormFieldModule, MatIconModule, MatInputModule, MatProgressSpinnerModule,
    MatSelectModule, DatePipe, TranslateModule, ProspectionSequencePanelComponent],
  template: `
    <details class="emails" [open]="open" (toggle)="opened($event)" data-availability-emails>
      <summary>{{ 'availabilityEmails.title' | translate }}</summary>
      @if (recipients === null) {
        <mat-spinner diameter="24" [attr.aria-label]="'common.loading' | translate"></mat-spinner>
      } @else if (!recipients.length) {
        <p class="hint" data-availability-emails-none>{{ 'availabilityEmails.none' | translate }}</p>
      } @else {
        <p class="hint">{{ 'availabilityEmails.hint' | translate }}</p>
        <div class="recipient-controls">
          <mat-form-field appearance="outline" subscriptSizing="dynamic" class="recipient-search">
            <mat-label>{{ 'common.search' | translate }}</mat-label>
            <mat-icon matPrefix>search</mat-icon>
            <input matInput [(ngModel)]="recipientQuery" [placeholder]="'availabilityEmails.searchRecipients' | translate" data-availability-recipient-search>
          </mat-form-field>
          <button mat-button type="button" (click)="selectAllVisible()" data-availability-select-all>{{ 'availabilityEmails.selectAll' | translate }}</button>
          <button mat-button type="button" (click)="selectNone()" [disabled]="!chosen.size" data-availability-select-none>{{ 'availabilityEmails.selectNone' | translate }}</button>
        </div>
        <ul class="recipients">
          @for (recipient of shownRecipients(); track recipient.id) {
            <li>
              <mat-checkbox [checked]="chosen.has(recipient.id)" (change)="toggle(recipient.id)" [attr.data-availability-recipient]="recipient.id">
                {{ recipient.name }} <span class="company">· {{ recipient.company }}
                  @if (recipient.answers) {
                    · {{ 'availabilityEmails.answers' | translate:{ count: recipient.answers } }}
                  }
                  @if (recipient.postings) {
                    · <span data-recipient-postings>{{ 'availabilityEmails.postings' | translate:{ count: recipient.postings } }}</span>
                  }
                  @if (recipient.related === false) {
                    · <span data-recipient-new>{{ 'availabilityEmails.noTieYet' | translate }}</span>
                  }
                  @if (recipient.missionEndsOn) {
                    · <span data-recipient-mission-ends>{{ 'availabilityEmails.missionEndsOn' | translate:{ date: (recipient.missionEndsOn | date:'d MMM') } }}</span>
                  }
                  @if (recipient.ratePaid) {
                    · <span data-recipient-rate-paid>{{ 'availabilityEmails.ratePaid' | translate:{ rate: recipient.ratePaid } }}</span>
                  }
                  @if (recipient.campaignOpportunities) {
                    · <span data-recipient-campaign-opportunities>{{ 'availabilityEmails.campaignOpportunities' | translate:{ count: recipient.campaignOpportunities } }}</span>
                  }
                  @if (recipient.silentCampaigns) {
                    · <span data-recipient-silent>{{ 'availabilityEmails.silentCampaigns' | translate:{ count: recipient.silentCampaigns } }}</span>
                  }
                  @if (recipient.emailBouncedAt) {
                    · <span class="bounced" [title]="recipient.emailBounceReason || ''" data-recipient-bounced>{{ 'contacts.emailBounced' | translate }}</span>
                  }
                </span>
              </mat-checkbox>
              @if (chosen.has(recipient.id)) {
                <button mat-button type="button" (click)="edit(recipient)" [attr.data-recipient-edit]="recipient.id"
                  [attr.aria-expanded]="editing === recipient.id">
                  {{ (own.has(recipient.id) ? 'availabilityEmails.edited' : 'availabilityEmails.edit') | translate }}
                </button>
                <button mat-button type="button" (click)="copyFor(recipient)" [attr.data-recipient-copy]="recipient.id"
                  [attr.aria-label]="'availabilityEmails.copyFor' | translate:{ name: recipient.name }">
                  {{ 'availabilityEmails.copy' | translate }}
                </button>
                @if (dossier && cvProfiles.length) {
                  <mat-form-field appearance="outline" subscriptSizing="dynamic" class="target-cv">
                    <mat-label>{{ 'availabilityEmails.targetCv' | translate }}</mat-label>
                    <mat-select [value]="targetCv(recipient)" (selectionChange)="setTargetCv(recipient, $event.value)"
                      [attr.data-recipient-cv]="recipient.id" [aria-label]="'availabilityEmails.targetCvFor' | translate:{ name: recipient.name }">
                      @for (profile of cvProfiles; track profile.id) {
                        <mat-option [value]="profile.id">{{ profile.name }}</mat-option>
                      }
                    </mat-select>
                  </mat-form-field>
                }
              }
              @if (editing === recipient.id) {
                <div class="own" [attr.data-recipient-own]="recipient.id">
                  <mat-form-field appearance="outline" class="full">
                    <mat-label>{{ 'availabilityEmails.ownBody' | translate:{ name: recipient.name } }}</mat-label>
                    <textarea matInput rows="6" maxlength="20000" [ngModel]="ownBody(recipient)" (ngModelChange)="setOwn(recipient, $event)"
                      data-recipient-own-body></textarea>
                  </mat-form-field>
                  @if (own.has(recipient.id)) {
                    <button mat-button type="button" (click)="resetOwn(recipient)" data-recipient-own-reset>
                      {{ 'availabilityEmails.reset' | translate }}
                    </button>
                  }
                </div>
              }
            </li>
          }
        </ul>
        @if (recipients.length > cap && !showAll) {
          <button mat-button type="button" (click)="showAll = true" data-availability-emails-show-all>
            {{ 'availabilityEmails.showAll' | translate:{ count: recipients.length } }}
          </button>
        }
        @if (emailTemplates.length) {
          <mat-form-field appearance="outline" class="full">
            <mat-label>{{ 'emails.template' | translate }}</mat-label>
            <mat-select [value]="selectedTemplateId" (selectionChange)="applyEmailTemplate($event.value)" data-availability-email-template>
              <mat-option [value]="null">{{ 'availabilityEmails.defaultTemplate' | translate }}</mat-option>
              @for (tpl of emailTemplates; track tpl.id) {
                <mat-option [value]="tpl.id">{{ tpl.name }}</mat-option>
              }
            </mat-select>
          </mat-form-field>
        }
        <mat-form-field appearance="outline" class="full">
          <mat-label>{{ 'availabilityEmails.subject' | translate }}</mat-label>
          <input matInput [(ngModel)]="subject" maxlength="200" data-availability-emails-subject>
        </mat-form-field>
        <mat-form-field appearance="outline" class="full">
          <mat-label>{{ 'availabilityEmails.body' | translate }}</mat-label>
          <textarea matInput [(ngModel)]="body" rows="8" maxlength="20000" data-availability-emails-body></textarea>
          <mat-hint>{{ 'availabilityEmails.variable' | translate }} · {{ availableVariablesHint }}</mat-hint>
        </mat-form-field>
        <mat-checkbox [(ngModel)]="dossier" data-availability-emails-dossier>{{ 'availabilityEmails.dossier' | translate }}</mat-checkbox>
        @if (dossier && cvProfiles.length) {
          <mat-form-field appearance="outline" class="full">
            <mat-label>{{ 'availabilityEmails.cvProfile' | translate }}</mat-label>
            <mat-select [(ngModel)]="cvProfileId" data-availability-emails-cv-profile>
              <mat-option [value]="null">{{ 'availabilityEmails.closestCv' | translate }}</mat-option>
              @for (profile of cvProfiles; track profile.id) {
                <mat-option [value]="profile.id">{{ profile.name }}</mat-option>
              }
            </mat-select>
          </mat-form-field>
        }
        <div class="when">
          <mat-form-field appearance="outline">
            <mat-label>{{ 'availabilityEmails.when' | translate }}</mat-label>
            <mat-select [(ngModel)]="days" data-availability-emails-days>
              <mat-option [value]="0">{{ 'availabilityEmails.now' | translate }}</mat-option>
              @for (count of spreads; track count) {
                <mat-option [value]="count">{{ 'availabilityEmails.over' | translate:{ count } }}</mat-option>
              }
            </mat-select>
            <mat-hint>{{ (days ? 'availabilityEmails.spreadHint' : 'availabilityEmails.nowHint') | translate }}</mat-hint>
          </mat-form-field>
          @if (days) {
            <mat-form-field appearance="outline">
              <mat-label>{{ 'availabilityEmails.dailyMax' | translate }}</mat-label>
              <input matInput type="number" min="1" max="50" [(ngModel)]="dailyMax" data-availability-emails-daily-max>
            </mat-form-field>
          }
        </div>
        <mat-checkbox [(ngModel)]="remind" data-availability-emails-remind>{{ 'availabilityEmails.remind' | translate }}</mat-checkbox>
        @if (remind) {
          <mat-form-field appearance="outline" class="full">
            <mat-label>{{ 'availabilityEmails.reminderBody' | translate }}</mat-label>
            <textarea matInput rows="4" maxlength="20000" [(ngModel)]="reminderBody" data-availability-emails-reminder-body></textarea>
            <mat-hint>{{ 'availabilityEmails.reminderHint' | translate }}</mat-hint>
          </mat-form-field>
        }
        @if (chosen.size > 100) {
          <p class="quota-warning" role="alert" data-availability-limit-warning>
            <mat-icon aria-hidden="true">warning</mat-icon>
            {{ 'availabilityEmails.maxRecipientsWarning' | translate:{ count: chosen.size, max: 100 } }}
          </p>
        }
        @if (!days && emailStatus && (emailStatus.sentToday + chosen.size > emailStatus.dailyMax)) {
          <p class="quota-warning" role="alert" data-availability-quota-warning>
            <mat-icon aria-hidden="true">warning</mat-icon>
            {{ 'availabilityEmails.quotaWarning' | translate:{ remaining: remainingQuota, count: chosen.size, max: emailStatus.dailyMax } }}
          </p>
        }
        <div class="row">
          <button mat-stroked-button type="button" (click)="writeEach()" data-availability-emails-ai
            [disabled]="writing || sending || !chosen.size || chosen.size > maxWritten || !body.trim()"
            [attr.aria-describedby]="chosen.size > maxWritten ? 'availability-emails-ai-max' : null">
            @if (writing) {
              <mat-spinner diameter="18" [attr.aria-label]="'common.loading' | translate"></mat-spinner>
            } @else {
              <mat-icon>auto_awesome</mat-icon>
            }
            {{ 'availabilityEmails.writeEach' | translate:{ count: chosen.size } }}
          </button>
          @if (chosen.size > maxWritten) {
            <span class="hint" id="availability-emails-ai-max">{{ 'availabilityEmails.writeEachMax' | translate:{ max: maxWritten } }}</span>
          }
          <button mat-flat-button color="primary" type="button" (click)="send()" data-availability-emails-send
            [disabled]="sending || !chosen.size || chosen.size > maxSelected || !subject.trim() || !body.trim()">
            @if (sending) {
              <mat-spinner diameter="18" [attr.aria-label]="'common.loading' | translate"></mat-spinner>
            } @else {
              <mat-icon>send</mat-icon>
            }
            {{ countKey(days ? 'availabilityEmails.schedule' : 'availabilityEmails.send', chosen.size) | translate:{ count: chosen.size } }}
          </button>
        </div>
        <app-prospection-sequence-panel [selectedContactIds]="chosenIds"></app-prospection-sequence-panel>
      }
      @if (memberMissions.length) {
        <h4 class="waiting-title">{{ 'availabilityEmails.memberMissions' | translate }}</h4>
        <ul class="waiting" data-availability-member-missions>
          @for (post of memberMissions; track post.id) {
            <li [attr.data-member-mission]="post.id">
              <span>{{ post.author.firstName }} {{ post.author.lastName }} · {{ post.details?.role || post.text.slice(0, 80) }}</span>
              <a mat-button [routerLink]="['/network/posts', post.id]" [attr.aria-label]="'availabilityEmails.memberMissionOpen' | translate:{ name: post.author.firstName }">
                {{ 'availabilityEmails.memberMissionReply' | translate }}
              </a>
            </li>
          }
        </ul>
      }
      @if (campaigns.length) {
        <h4 class="waiting-title">{{ 'availabilityEmails.campaigns' | translate }}</h4>
        <ul class="campaigns" data-availability-campaigns>
          @for (campaign of campaigns; track campaign.id) {
            <li [attr.data-campaign]="campaign.id">
              <span class="name">{{ campaign.name }} · {{ campaign.startedAt | date:'d MMM y' }}</span>
              <span class="results">{{ 'availabilityEmails.results' | translate:{ sent: campaign.sent, answered: campaign.answered,
                opportunities: campaign.opportunities, interviews: campaign.interviews ?? 0, won: campaign.won } }}
                @if (campaign.interested) {
                  · <span data-campaign-interested>{{ countKey('availabilityEmails.interested', campaign.interested) | translate:{ count: campaign.interested } }}</span>
                }
                @if (campaign.waiting) {
                  · {{ 'availabilityEmails.stillWaiting' | translate:{ count: campaign.waiting } }}
                }
              </span>
              @if (campaign.waiting) {
                <button mat-button color="warn" type="button" (click)="cancelCampaignWaiting(campaign)" [attr.data-campaign-cancel-waiting]="campaign.id">
                  <mat-icon>cancel_schedule_send</mat-icon>{{ 'availabilityEmails.cancelCampaignWaiting' | translate }}
                </button>
              }
              @if (newTargets(campaign).length) {
                <button mat-button type="button" (click)="prospectAgain(campaign)" [attr.data-campaign-again]="campaign.id">
                  <mat-icon>replay</mat-icon>{{ 'availabilityEmails.again' | translate:{ count: newTargets(campaign).length } }}
                </button>
              }
            </li>
          }
        </ul>
      }
      @if (waiting.length) {
        <div class="waiting-header">
          <h4 class="waiting-title">{{ 'availabilityEmails.waiting' | translate:{ count: waiting.length } }}</h4>
          @if (waiting.length > 1) {
            <button mat-button color="warn" type="button" (click)="cancelAllWaiting()" data-availability-cancel-all>
              {{ 'availabilityEmails.cancelAllWaiting' | translate }}
            </button>
          }
        </div>
        <ul class="waiting" data-availability-emails-waiting>
          @for (email of waiting; track email.id) {
            <li [attr.data-scheduled-email]="email.id" [class.failed]="!!email.failedAt">
              <span>{{ email.name }}@if (email.company) { · {{ email.company }} }
                @if (email.failedAt) {
                  · <strong class="failed-badge" [title]="email.lastError || ''" data-scheduled-email-failed>{{ 'availabilityEmails.failedTag' | translate }}</strong>
                  @if (email.lastError) {
                    <span class="error-detail">({{ email.lastError }})</span>
                  }
                } @else {
                  · {{ email.sendAt | date:'EEE d MMM, HH:mm' }}
                }
                @if (email.reminder) {
                  · {{ 'availabilityEmails.reminderTag' | translate }}
                }</span>
              <span class="waiting-actions">
                @if (email.failedAt) {
                  <button mat-button type="button" color="primary" (click)="retryScheduled(email)" data-scheduled-email-retry>{{ 'common.retry' | translate }}</button>
                }
                <button mat-button type="button" (click)="cancel(email)" data-scheduled-email-cancel>
                  {{ (email.failedAt ? 'common.dismiss' : 'common.cancel') | translate }}
                </button>
              </span>
            </li>
          }
        </ul>
      }
    </details>
  `,
  styles: [`
    .emails { margin-top: 16px; }
    summary { cursor: pointer; font-weight: 500; padding: 8px 0; }
    .hint { color: var(--app-text-muted); font-size: .875rem; }
    .recipient-controls { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-bottom: 8px; }
    .recipient-search { flex: 1 1 200px; }
    .quota-warning { display: flex; align-items: center; gap: 6px; margin: 8px 0; color: var(--app-warning, #b26a00); font-size: .875rem; }
    .waiting-header { display: flex; align-items: center; justify-content: space-between; gap: 8px; flex-wrap: wrap; }
    .recipients { list-style: none; margin: 0 0 12px; padding: 0; }
    .company { color: var(--app-text-muted); }
    .full { width: 100%; }
    .own { margin: 4px 0 8px 32px; }
    .target-cv { width: 200px; max-width: 100%; margin: 4px 0 4px 8px; vertical-align: middle; }
    .row { display: flex; flex-wrap: wrap; align-items: center; justify-content: flex-end; gap: 8px; margin-top: 8px; }
    .when { display: flex; flex-wrap: wrap; gap: 0 12px; margin-top: 12px; }
    .when mat-form-field { flex: 1 1 200px; }
    .waiting-title { margin: 16px 0 4px; font-weight: 500; }
    .waiting { list-style: none; margin: 0; padding: 0; }
    .campaigns { list-style: none; margin: 0 0 8px; padding: 0; }
    .campaigns li { display: flex; flex-wrap: wrap; justify-content: space-between; gap: 2px 8px; padding: 4px 0; }
    .campaigns .results { color: var(--app-text-muted); font-size: .875rem; }
    .waiting li { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 4px 8px; }
    mat-spinner { display: inline-block; margin-right: 8px; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class AvailabilityEmailsComponent implements OnInit {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  @Input() language: DocumentLanguage = 'FR';
  /** The day the workspace is available from, for the subject. */
  @Input() availableFrom: string | null = null;
  /** What the announcement says, put after the greeting when the section opens. */
  @Input() text = '';
  /** The network members' missions that fit the profile best, to answer on the network. */
  memberMissions: NetworkPost[] = [];

  /** Opened at once, its email written, as **Prospect** opens it. */
  @Input() open = false;

  private readonly contacts = inject(ContactService);
  private readonly ai = inject(AiService);
  private readonly network = inject(NetworkService);
  private readonly copier = inject(CopyService);
  private readonly profiles = inject(CvProfileService);
  private readonly emailTemplateService = inject(EmailTemplateService, { optional: true });
  private readonly userService = inject(UserManagementService, { optional: true });
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly translate = inject(TranslateService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly injector = inject(Injector);
  private readonly destroyRef = inject(DestroyRef);

  readonly availableVariablesHint = EMAIL_VARIABLES.map(v => `{{${v}}}`).join(' ');
  emailTemplates: EmailTemplate[] = [];
  selectedTemplateId: number | null = null;
  private userProfile: UserProfile | null = null;
  private bookingPage: BookingPage | null = null;

  recipients: AvailabilityRecipient[] | null = null;
  recipientQuery = '';
  emailStatus: ContactEmailStatus | null = null;
  readonly chosen = new Set<number>();
  get chosenIds(): number[] { return Array.from(this.chosen); }
  subject = '';
  body = '';
  dossier = true;
  /** The active CV profiles, to attach one of them as the dossier. */
  cvProfiles: CvProfile[] = [];
  /** The CV profile attached; none for the one closest to what each company asks for. */
  cvProfileId: number | null = null;
  /** The CV profile closest to what each contact's company asks for, by contact. */
  readonly closestCv = new Map<number, number>();
  /** The CV profile chosen for one contact, by contact, in place of the one chosen for all or the closest. */
  readonly targetCvs = new Map<number, number>();
  sending = false;
  /** 0 to send now, else over how many working days. */
  days = 0;
  dailyMax = 15;
  readonly spreads = [1, 2, 3, 5];
  waiting: ScheduledEmail[] = [];
  /** The latest campaigns and what came of them. */
  campaigns: ProspectionCampaign[] = [];
  /** Messages written for one contact, by contact, in place of the shared one. */
  readonly own = new Map<number, string>();
  /** The contact whose message is open for editing. */
  editing: number | null = null;

  private optionalService<T>(token: ProviderToken<T>): T | null {
    try {
      return this.injector.get(token);
    } catch {
      return null;
    }
  }

  ngOnInit(): void {
    this.optionalService(BookingService)?.page().pipe(catchError(() => of(null)), takeUntilDestroyed(this.destroyRef)).subscribe(page => {
      this.bookingPage = page;
    });
    this.contacts.emailStatus?.()?.pipe(catchError(() => of(null)), takeUntilDestroyed(this.destroyRef)).subscribe(status => {
      this.emailStatus = status;
      this.changes.markForCheck();
    });
    if (this.open) {
      this.write();
    }
    // The members passing on missions that fit the profile best: to answer on the network rather than by email.
    this.network.missions(0, { bestMatch: true, hideTaken: true }, true).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: page => {
        this.memberMissions = (page.posts ?? []).slice(0, MEMBER_MISSIONS);
        this.changes.markForCheck();
      },
      error: () => this.memberMissions = []
    });
    this.contacts.availabilityRecipients().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: recipients => {
        this.recipients = recipients;
        this.loadClosestCvs();
        this.changes.markForCheck();
      },
      error: () => {
        this.recipients = [];
        this.changes.markForCheck();
      }
    });
    this.profiles.list(true).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: profiles => {
        this.cvProfiles = profiles.filter(profile => !profile.archived);
        this.loadClosestCvs();
        this.changes.markForCheck();
      },
      error: () => this.cvProfiles = []
    });
    this.emailTemplateService?.list().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: templates => {
        this.emailTemplates = Array.isArray(templates) ? [...templates].sort((a, b) => a.name.localeCompare(b.name)) : [];
        this.changes.markForCheck();
      },
      error: () => this.emailTemplates = []
    });
    this.userService?.getUserProfile().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: profile => {
        this.userProfile = profile;
        this.changes.markForCheck();
      },
      error: () => this.userProfile = null
    });
    this.loadWaiting();
    this.loadCampaigns();
  }

  /** Applies a saved custom EmailTemplate (or restores the default availability wording when null). */
  applyEmailTemplate(templateId: number | null): void {
    this.selectedTemplateId = templateId;
    if (templateId === null) {
      this.write();
      return;
    }
    const chosen = this.emailTemplates.find(t => t.id === templateId);
    if (!chosen) {
      return;
    }
    this.subject = chosen.subject;
    this.body = chosen.body;
    this.changes.markForCheck();
  }

  /** Each listed contact's closest CV profile, 100 at a time, once both the contacts and the profiles are in. */
  private loadClosestCvs(): void {
    const ids = (this.recipients ?? []).map(recipient => recipient.id).filter(id => !this.closestCv.has(id));
    if (!this.cvProfiles.length || !ids.length) {
      return;
    }
    for (let start = 0; start < ids.length; start += TARGETS_AT_ONCE) {
      this.contacts.targetCvProfiles(ids.slice(start, start + TARGETS_AT_ONCE)).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: targets => {
          (Array.isArray(targets) ? targets : []).forEach(target => this.closestCv.set(target.contactId, target.id));
          this.changes.markForCheck();
        },
        error: () => undefined
      });
    }
  }

  /** The CV profile the email to the contact carries: chosen for them, else for all, else the closest to their company's asks. */
  targetCv(recipient: AvailabilityRecipient): number | null {
    return this.targetCvs.get(recipient.id) ?? this.cvProfileId ?? this.closestCv.get(recipient.id) ?? null;
  }

  setTargetCv(recipient: AvailabilityRecipient, profileId: number): void {
    this.targetCvs.set(recipient.id, profileId);
  }

  private loadCampaigns(): void {
    this.contacts.campaigns().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: campaigns => {
        this.campaigns = Array.isArray(campaigns) ? campaigns : [];
        this.changes.markForCheck();
      },
      error: () => undefined
    });
  }

  /** The contacts listed today that the campaign did not write to. */
  newTargets(campaign: ProspectionCampaign): AvailabilityRecipient[] {
    const reached = new Set(campaign.contactIds ?? []);
    return (this.recipients ?? []).filter(recipient => !reached.has(recipient.id));
  }

  /**
   * Starts again from a campaign: its subject, and every contact listed today that it did not write to ticked, but for
   * those {@link SILENT_LIMIT} campaigns or more wrote to without an answer (left for the user to tick).
   */
  prospectAgain(campaign: ProspectionCampaign): void {
    this.chosen.clear();
    const targets = this.newTargets(campaign);
    targets.filter(recipient => (recipient.silentCampaigns ?? 0) < SILENT_LIMIT).forEach(recipient => this.chosen.add(recipient.id));
    this.subject = campaign.name;
    const left = targets.length - this.chosen.size;
    this.notifications.info(left ? 'availabilityEmails.againReadyLeftOut' : 'availabilityEmails.againReady', 6000,
      left ? { count: this.chosen.size, left } : { count: this.chosen.size });
  }

  /** A new campaign for this sending, named after its subject; none (the emails still go) when it cannot be started. */
  private campaign(): Observable<number | null> {
    return this.contacts.startCampaign(this.subject.trim()).pipe(map(campaign => campaign.id), catchError(() => of(null)));
  }

  private loadWaiting(): void {
    this.contacts.scheduledEmails().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: waiting => {
        this.waiting = Array.isArray(waiting) ? waiting : [];
        this.changes.markForCheck();
      },
      error: () => undefined
    });
  }

  /** Cancels a waiting email or dismisses a failed one. */
  cancel(email: ScheduledEmail): void {
    this.contacts.cancelScheduledEmail(email.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.waiting = this.waiting.filter(other => other !== email);
        this.changes.markForCheck();
      },
      error: () => this.notifications.error('availabilityEmails.cancelFailed')
    });
  }

  /** Re-queues a failed scheduled email to be tried again shortly. */
  retryScheduled(email: ScheduledEmail): void {
    this.contacts.retryScheduledEmail(email.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: updated => {
        this.waiting = this.waiting.map(other => other.id === email.id ? updated : other);
        this.notifications.success('availabilityEmails.retried');
        this.changes.markForCheck();
      },
      error: () => this.notifications.error('availabilityEmails.retryFailed')
    });
  }

  /** Writes the subject and the message once, as the section opens, from the announcement if written. */
  opened(event: Event): void {
    if (!(event.target as HTMLDetailsElement).open || this.body) {
      return;
    }
    this.write();
  }

  /** Writes the subject, the message and the reminder from the availability date and the network post. */
  private write(): void {
    const english = this.language === 'EN';
    const from = this.availableFrom ? new Date(this.availableFrom + 'T00:00:00').toLocaleDateString(english ? 'en-GB' : 'fr-FR',
      { day: 'numeric', month: 'long', year: 'numeric' }) : null;
    this.subject = from ? (english ? `Available from ${from}` : `Disponible à partir du ${from}`) : (english ? 'My availability' : 'Ma disponibilité');
    this.reminderBody = this.translate.instant('availabilityEmails.reminderText');
    this.body = (english ? 'Hello {{firstName}},\n\n' : 'Bonjour {{firstName}},\n\n') + (this.text.trim() ||
      this.translate.instant('availabilityEmails.defaultText')) + (this.dossier ? '\n\n' + this.translate.instant('availabilityEmails.attached') : '');
    this.changes.markForCheck();
  }

  get remainingQuota(): number {
    if (!this.emailStatus) {
      return 50;
    }
    return Math.max(0, this.emailStatus.dailyMax - this.emailStatus.sentToday);
  }

  /** Filtered recipients matching the optional search box. */
  filteredRecipients(): AvailabilityRecipient[] {
    const all = this.recipients ?? [];
    const q = this.recipientQuery.trim().toLowerCase();
    if (!q) {
      return all;
    }
    return all.filter(r =>
      (r.name ?? '').toLowerCase().includes(q) ||
      (r.company ?? '').toLowerCase().includes(q) ||
      (r.email ?? '').toLowerCase().includes(q));
  }

  selectAllVisible(): void {
    const remaining = Math.max(0, TARGETS_AT_ONCE - this.chosen.size);
    let added = 0;
    for (const recipient of this.filteredRecipients()) {
      if (added >= remaining) {
        break;
      }
      if (!this.chosen.has(recipient.id)) {
        this.chosen.add(recipient.id);
        added++;
      }
    }
    this.changes.markForCheck();
  }

  selectNone(): void {
    this.chosen.clear();
    this.changes.markForCheck();
  }

  cancelAllWaiting(): void {
    this.confirm.confirm({
      messageKey: 'availabilityEmails.cancelAllConfirm',
      confirmKey: 'availabilityEmails.cancelAllWaiting',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed) {
        return;
      }
      this.contacts.cancelScheduledEmailsBulk().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.waiting = [];
          this.notifications.success('availabilityEmails.cancelledAll');
          this.loadCampaigns();
          this.changes.markForCheck();
        },
        error: () => this.notifications.error('availabilityEmails.cancelFailed')
      });
    });
  }

  cancelCampaignWaiting(campaign: ProspectionCampaign): void {
    this.confirm.confirm({
      messageKey: 'availabilityEmails.cancelCampaignConfirm',
      confirmKey: 'availabilityEmails.cancelCampaignWaiting',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed) {
        return;
      }
      this.contacts.cancelCampaignScheduledEmails(campaign.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.notifications.success('availabilityEmails.cancelledAll');
          this.loadWaiting();
          this.loadCampaigns();
        },
        error: () => this.notifications.error('availabilityEmails.cancelFailed')
      });
    });
  }

  toggle(id: number): void {
    if (this.chosen.has(id)) {
      this.chosen.delete(id);
    } else {
      this.chosen.add(id);
    }
  }

  /** One email to each contact ticked, one after the other; those that could not go are said and stay ticked. */
  send(): void {
    const recipients = (this.recipients ?? []).filter(recipient => this.chosen.has(recipient.id));
    if (!recipients.length || this.sending || !this.subject.trim() || !this.body.trim()) {
      return;
    }
    this.sending = true;
    if (this.days) {
      this.campaign().pipe(takeUntilDestroyed(this.destroyRef)).subscribe(campaignId => this.schedule(recipients, campaignId));
      return;
    }
    let campaign: number | null = null;
    this.campaign().pipe(
      switchMap(campaignId => {
        campaign = campaignId;
        return from(recipients).pipe(
          concatMap(recipient => this.contacts.sendEmail(recipient.id, {
            ...this.written(recipient), track: false, copy: false, language: this.language, dossier: this.dossier, campaignId,
            cvProfileId: this.dossier ? this.targetCvs.get(recipient.id) ?? this.cvProfileId : null
          }).pipe(map(() => ({ recipient, sent: true })), catchError(() => of({ recipient, sent: false })))),
          toArray());
      }),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(results => {
      this.sending = false;
      const sent = results.filter(result => result.sent);
      this.planReminders(campaign, sent.map(result => result.recipient));
      sent.forEach(result => {
        this.chosen.delete(result.recipient.id);
        this.own.delete(result.recipient.id);
      });
      const failed = results.filter(result => !result.sent).map(result => result.recipient.name);
      if (sent.length) {
        this.notifications.success(countKey('availabilityEmails.sent', sent.length), 4000, { count: sent.length });
      }
      if (failed.length) {
        this.notifications.error('availabilityEmails.failed', 8000, { names: failed.join(', ') });
      }
      this.contacts.emailStatus?.()?.pipe(catchError(() => of(this.emailStatus)), takeUntilDestroyed(this.destroyRef)).subscribe(status => {
        this.emailStatus = status;
        this.changes.markForCheck();
      });
      this.loadCampaigns();
      this.changes.markForCheck();
    });
  }

  /** Plans one email each over the working days chosen; nothing is planned when the server refuses. */
  private schedule(recipients: AvailabilityRecipient[], campaignId: number | null): void {
    const dailyMax = Math.min(50, Math.max(1, Math.round(Number(this.dailyMax) || 1)));
    this.contacts.scheduleEmails({
      emails: recipients.map(recipient => ({ contactId: recipient.id, ...this.written(recipient),
        ...(this.dossier && this.targetCvs.has(recipient.id) ? { cvProfileId: this.targetCvs.get(recipient.id) } : {}) })),
      dossier: this.dossier, language: this.language, days: this.days, dailyMax, campaignId, cvProfileId: this.dossier ? this.cvProfileId : null
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: planned => {
        this.sending = false;
        recipients.forEach(recipient => {
          this.chosen.delete(recipient.id);
          this.own.delete(recipient.id);
        });
        this.notifications.success(countKey('availabilityEmails.scheduled', planned.length), 6000, { count: planned.length });
        this.planReminders(campaignId, recipients);
        this.loadWaiting();
        this.loadCampaigns();
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.sending = false;
        this.notifications.error(error.status === 409 ? 'availabilityEmails.waitingLimit' : 'availabilityEmails.scheduleFailed');
        this.changes.markForCheck();
      }
    });
  }

  /** Whether the contacts who do not answer get one reminder 5 working days after their email, and its message. */
  remind = false;
  reminderBody = '';

  /** Plans the campaign's reminders for these contacts, when asked; said when they cannot be. */
  private planReminders(campaignId: number | null, recipients: AvailabilityRecipient[]): void {
    if (!this.remind || campaignId === null || !recipients.length || !this.reminderBody.trim()) {
      return;
    }
    const prefix = this.language === 'EN' ? 'Re: ' : 'Re : ';
    const rawSubject = this.subject.trim();
    this.contacts.scheduleReminders(campaignId, recipients.map(recipient => ({
      contactId: recipient.id,
      subject: prefix + this.personalise(rawSubject, recipient),
      body: this.personalise(this.reminderBody, recipient)
    })), this.language).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: planned => {
        this.notifications.info(countKey('availabilityEmails.remindersPlanned', planned.length), 6000, { count: planned.length });
        this.loadWaiting();
      },
      error: (error: HttpErrorResponse) => this.notifications.error(error.status === 409 ? 'availabilityEmails.waitingLimit' :
        'availabilityEmails.remindersFailed')
    });
  }

  /** Copies a contact's message as it would go, to send it another way (a LinkedIn message, a candidate portal). */
  copyFor(recipient: AvailabilityRecipient): void {
    this.copier.copy(this.written(recipient).body, 'availabilityEmails.copied');
  }

  /** Opens or closes the message of one contact, written from the shared one until changed. */
  edit(recipient: AvailabilityRecipient): void {
    this.editing = this.editing === recipient.id ? null : recipient.id;
  }

  /** The list shows the likeliest this many contacts first; **Show all** lists the others. */
  readonly cap = 20;
  showAll = false;

  shownRecipients(): AvailabilityRecipient[] {
    const all = this.filteredRecipients();
    return this.showAll || this.recipientQuery.trim() ? all : all.slice(0, this.cap);
  }

  /** At most this many contacts get their own message written by AI at once. */
  readonly maxWritten = 20;
  readonly maxSelected = TARGETS_AT_ONCE;
  writing = false;

  /**
   * Writes each ticked contact's own message with AI from the shared one: kept as their own message, to read with
   * **Edit** before sending; nothing is sent.
   */
  writeEach(): void {
    const ids = [...this.chosen];
    if (this.writing || this.sending || !ids.length || ids.length > this.maxWritten || !this.body.trim()) {
      return;
    }
    this.writing = true;
    this.ai.prospectionMessages(this.subject.trim(), this.body, ids, this.language).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: messages => {
        this.writing = false;
        messages.forEach(message => this.own.set(message.contactId, message.body));
        this.notifications.success('availabilityEmails.writtenEach', 6000, { count: messages.length });
        this.changes.markForCheck();
      },
      error: () => {
        this.writing = false;
        this.notifications.error('availabilityEmails.writeEachError');
        this.changes.markForCheck();
      }
    });
  }

  ownBody(recipient: AvailabilityRecipient): string {
    return this.own.get(recipient.id) ?? this.personalise(this.body, recipient);
  }

  setOwn(recipient: AvailabilityRecipient, body: string): void {
    if (!body.trim()) {
      this.own.delete(recipient.id);
      return;
    }
    this.own.set(recipient.id, body);
  }

  resetOwn(recipient: AvailabilityRecipient): void {
    this.own.delete(recipient.id);
  }

  /** The subject and message for one contact: its own message if written, else the shared one with its details in place. */
  private written(recipient: AvailabilityRecipient): { subject: string; body: string } {
    const own = this.own.get(recipient.id);
    return {
      subject: this.personalise(this.subject.trim(), recipient),
      body: own?.trim() ? own : this.personalise(this.body, recipient)
    };
  }

  /** Replaces `{{mission}}` plus all standard `EMAIL_VARIABLES` using `fillTemplate()`. */
  private personalise(text: string, recipient: AvailabilityRecipient): string {
    const mission = recipient.mission?.trim();
    const withMission = mission ? text.replaceAll('{{mission}}', mission)
      : text.split('\n').filter(line => !line.includes('{{mission}}')).join('\n');
    const firstName = recipient.firstName?.trim() || recipient.name;
    const nameParts = recipient.name.trim().split(/\s+/);
    const lastName = nameParts.length > 1 ? nameParts.slice(1).join(' ') : undefined;
    const profile = this.userProfile;
    const english = this.language === 'EN';
    const availability = this.availableFrom
      ? new Date(this.availableFrom + 'T00:00:00').toLocaleDateString(english ? 'en-GB' : 'fr-FR',
        { day: 'numeric', month: 'long', year: 'numeric' })
      : undefined;
    const publicProfile = profile?.publicProfileSlug
      ? `${globalThis.location.origin}/p/${profile.publicProfileSlug}` : undefined;
    const bookingLink = this.bookingPage?.settings.enabled && this.bookingPage.slug
      ? `${globalThis.location.origin}/book/${this.bookingPage.slug}` : undefined;
    const values: EmailValues = {
      firstName,
      lastName,
      company: recipient.company,
      role: mission || undefined,
      rate: profile?.targetDailyRate ? `${profile.targetDailyRate} €` : undefined,
      availability,
      myName: profile ? `${profile.firstName ?? ''} ${profile.lastName ?? ''}`.trim() : undefined,
      myPhone: profile?.phone,
      myEmail: profile?.email,
      myTitle: profile?.position,
      publicProfile,
      bookingLink,
      privacyNotice: profile ? this.translate.instant('emails.privacyNotice', {
        name: `${profile.firstName ?? ''} ${profile.lastName ?? ''}`.trim(),
        basis: this.translate.instant('contacts.privacy.bases.LEGITIMATE_INTEREST').toLowerCase()
      }) : undefined
    };
    return fillTemplate(withMission, values);
  }
}
