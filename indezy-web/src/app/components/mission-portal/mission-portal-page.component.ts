import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatTabsModule } from '@angular/material/tabs';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { PublicMissionPortal } from '../../models';
import { MissionPortalService } from '../../services/mission-portal/mission-portal.service';
import { NotificationService } from '../../services/notification/notification.service';
import { getAppLocale } from '../../shared/locale/app-locale';
import { saveBlob } from '../../shared/utils/download-file';

@Component({
  selector: 'app-mission-portal-page',
  imports: [
    DatePipe,
    DecimalPipe,
    FormsModule,
    MatButtonModule,
    MatCardModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatProgressBarModule,
    MatProgressSpinnerModule,
    MatTabsModule,
    TranslateModule
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="portal-page" data-public-mission-portal>
      @if (loading) {
        <div class="center"><mat-spinner diameter="36" [attr.aria-label]="'common.loading' | translate"></mat-spinner></div>
      } @else if (notFound || !portal) {
        <mat-card class="empty-card">
          <mat-icon aria-hidden="true">link_off</mat-icon>
          <h1>{{ 'missionPortal.public.invalidTitle' | translate }}</h1>
          <p>{{ 'missionPortal.public.invalidBody' | translate }}</p>
        </mat-card>
      } @else {
        <header class="portal-header" [style.border-top-color]="portal.seller.accentColor || '#4f46e5'">
          <div>
            <p class="seller-name">{{ portal.seller.name }}</p>
            <h1>{{ portal.missionRole }}</h1>
            <p class="meta">
              @if (portal.clientName) { {{ portal.clientName }} · }
              {{ portal.label }}
              @if (portal.startDate) { · {{ portal.startDate | date:'mediumDate':undefined:activeLocale }} }
              @if (portal.endDate) { → {{ portal.endDate | date:'mediumDate':undefined:activeLocale }} }
            </p>
          </div>
          <div class="header-actions">
            <button mat-stroked-button type="button" (click)="switchLang()" [attr.aria-label]="'missionPortal.public.switchLanguage' | translate">{{ currentLang === 'fr' ? 'EN' : 'FR' }}</button>
            <button mat-stroked-button type="button" (click)="printPage()">
              <mat-icon>print</mat-icon>{{ 'common.print' | translate }}
            </button>
          </div>
        </header>

        <mat-tab-group>
          @if (portal.showCras) {
            <mat-tab [label]="'missionPortal.modules.cras' | translate">
              <div class="tab-body">
                @if (portal.cras.length === 0) {
                  <p class="empty-note">{{ 'missionPortal.public.noCras' | translate }}</p>
                } @else {
                  <div class="cards-stack">
                    @for (cra of portal.cras; track cra.id) {
                      <mat-card>
                        <mat-card-content class="row-card">
                          <div>
                            <strong>{{ cra.year }}-{{ cra.month < 10 ? '0' + cra.month : cra.month }}</strong>
                            <span class="sub">{{ cra.workedDays | number:'1.1-2':activeLocale }} {{ 'missionPortal.public.days' | translate }} · {{ 'activityReports.statuses.' + cra.status | translate }}</span>
                            @if (cra.validatorName) {
                              <small class="sub">{{ cra.validatorName }} @if (cra.decidedAt) { · {{ cra.decidedAt | date:'mediumDate':undefined:activeLocale }} }</small>
                            }
                          </div>
                          <div class="row-actions">
                            <button mat-stroked-button type="button" [disabled]="downloadingKey === 'cra:' + cra.id" (click)="downloadCra(cra.id)">
                              <mat-icon>picture_as_pdf</mat-icon>PDF
                            </button>
                            @if (cra.status === 'SUBMITTED') {
                              <button mat-flat-button color="primary" type="button" (click)="decidingCraId = cra.id" data-portal-decide-cra>
                                {{ 'missionPortal.public.validateOrComment' | translate }}
                              </button>
                            }
                          </div>
                        </mat-card-content>
                        @if (decidingCraId === cra.id) {
                          <mat-card-content class="decision-box">
                            <mat-form-field appearance="outline" subscriptSizing="dynamic">
                              <mat-label>{{ 'missionPortal.public.validatorName' | translate }}</mat-label>
                              <input matInput type="text" maxlength="120" [(ngModel)]="validatorName" autocomplete="name">
                            </mat-form-field>
                            <mat-form-field appearance="outline" subscriptSizing="dynamic">
                              <mat-label>{{ 'missionPortal.public.comment' | translate }}</mat-label>
                              <input matInput type="text" maxlength="1000" [(ngModel)]="decisionComment" autocomplete="off">
                            </mat-form-field>
                            <div class="row-actions">
                              <button mat-flat-button color="primary" type="button" [disabled]="!validatorName.trim() || deciding" (click)="submitDecision(cra.id, true)">
                                {{ 'missionPortal.public.approve' | translate }}
                              </button>
                              <button mat-stroked-button color="warn" type="button" [disabled]="!validatorName.trim() || !decisionComment.trim() || deciding" (click)="submitDecision(cra.id, false)">
                                {{ 'missionPortal.public.requestCorrections' | translate }}
                              </button>
                            </div>
                          </mat-card-content>
                        }
                      </mat-card>
                    }
                  </div>
                }
              </div>
            </mat-tab>
          }

          @if (portal.showInvoices) {
            <mat-tab [label]="'missionPortal.modules.invoices' | translate">
              <div class="tab-body">
                @if (portal.invoices.length === 0) {
                  <p class="empty-note">{{ 'missionPortal.public.noInvoices' | translate }}</p>
                } @else {
                  <div class="cards-stack">
                    @for (inv of portal.invoices; track inv.id) {
                      <mat-card>
                        <mat-card-content class="row-card">
                          <div>
                            <strong>{{ inv.number }}</strong>
                            <span class="sub">{{ inv.totalTtc | number:'1.2-2':activeLocale }} {{ inv.currency }} · {{ 'invoices.statuses.' + inv.status | translate }}</span>
                            @if (inv.issueDate) { <small class="sub">{{ inv.issueDate | date:'mediumDate':undefined:activeLocale }}</small> }
                          </div>
                          <button mat-stroked-button type="button" [disabled]="downloadingKey === 'inv:' + inv.id" (click)="downloadInvoice(inv.id, inv.number)">
                            <mat-icon>picture_as_pdf</mat-icon>PDF
                          </button>
                        </mat-card-content>
                      </mat-card>
                    }
                  </div>
                }
              </div>
            </mat-tab>
          }

          @if (portal.showPurchaseOrders) {
            <mat-tab [label]="'missionPortal.modules.purchaseOrders' | translate">
              <div class="tab-body">
                @if (portal.purchaseOrders.length === 0) {
                  <p class="empty-note">{{ 'missionPortal.public.noPos' | translate }}</p>
                } @else {
                  <div class="cards-stack">
                    @for (po of portal.purchaseOrders; track po.id) {
                      <mat-card>
                        <mat-card-content class="po-card">
                          <div class="po-head">
                            <strong>{{ po.number }}</strong>
                            @if (po.dayCeiling) {
                              <span>{{ po.workedDays | number:'1.1-1':activeLocale }} / {{ po.dayCeiling | number:'1.1-1':activeLocale }} {{ 'missionPortal.public.days' | translate }}</span>
                            } @else if (po.amountCeiling) {
                              <span>{{ po.consumedAmount | number:'1.0-0':activeLocale }} / {{ po.amountCeiling | number:'1.0-0':activeLocale }} €</span>
                            }
                          </div>
                          <mat-progress-bar mode="determinate" [value]="poPercent(po)"
                            [attr.aria-label]="('missionPortal.modules.purchaseOrders' | translate) + ' ' + po.number"></mat-progress-bar>
                        </mat-card-content>
                      </mat-card>
                    }
                  </div>
                }
              </div>
            </mat-tab>
          }

          @if (portal.showCompliancePack) {
            <mat-tab [label]="'missionPortal.modules.compliance' | translate">
              <div class="tab-body">
                @if (portal.complianceDocuments.length === 0) {
                  <p class="empty-note">{{ 'missionPortal.public.noCompliance' | translate }}</p>
                } @else {
                  <div class="cards-stack">
                    @for (doc of portal.complianceDocuments; track doc.id) {
                      <mat-card>
                        <mat-card-content class="row-card">
                          <div>
                            <strong>{{ doc.label || doc.fileName }}</strong>
                            <span class="sub">
                              {{ 'compliance.types.' + doc.type | translate }}
                              @if (doc.expiresOn) { · {{ 'missionPortal.public.validUntil' | translate }} {{ doc.expiresOn | date:'mediumDate':undefined:activeLocale }} }
                            </span>
                          </div>
                          <button mat-stroked-button type="button" [disabled]="downloadingKey === 'doc:' + doc.id" (click)="downloadCompliance(doc.id, doc.fileName)">
                            <mat-icon>download</mat-icon>{{ 'common.download' | translate }}
                          </button>
                        </mat-card-content>
                      </mat-card>
                    }
                  </div>
                }
              </div>
            </mat-tab>
          }
        </mat-tab-group>
      }
    </div>
  `,
  styles: [`
    .portal-page { max-width: 960px; margin: 24px auto; padding: 0 16px 40px; }
    .center { display: flex; justify-content: center; padding: 48px; }
    .empty-card { padding: 32px; text-align: center; display: flex; flex-direction: column; align-items: center; gap: 8px; }
    .portal-header {
      display: flex; flex-wrap: wrap; justify-content: space-between; align-items: flex-start; gap: 12px;
      padding: 20px; margin-bottom: 16px; border-radius: 12px; border-top: 4px solid #4f46e5;
      background: var(--app-surface);
    }
    .portal-header h1 { margin: 4px 0; font-size: 1.5rem; }
    .seller-name { margin: 0; font-weight: 600; opacity: 0.8; }
    .meta { margin: 0; font-size: 0.875rem; opacity: 0.75; }
    .header-actions { display: flex; gap: 8px; }
    .tab-body { padding-top: 16px; }
    .cards-stack { display: flex; flex-direction: column; gap: 12px; }
    .row-card { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 12px; }
    .row-actions { display: flex; flex-wrap: wrap; gap: 8px; }
    .sub { display: block; font-size: 0.8125rem; opacity: 0.75; }
    .decision-box { display: flex; flex-direction: column; gap: 10px; border-top: 1px solid rgba(128,128,128,0.2); padding-top: 12px; }
    .po-card { display: flex; flex-direction: column; gap: 8px; }
    .po-head { display: flex; justify-content: space-between; align-items: center; }
    .empty-note { opacity: 0.75; }
  `]
})
export class MissionPortalPageComponent implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly api = inject(MissionPortalService);
  private readonly translate = inject(TranslateService);
  private readonly notifications = inject(NotificationService);
  private readonly cdr = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  token = '';
  loading = true;
  notFound = false;
  portal: PublicMissionPortal | null = null;
  decidingCraId: number | null = null;
  deciding = false;
  downloadingKey: string | null = null;
  validatorName = '';
  decisionComment = '';

  get currentLang(): string {
    return this.translate.getCurrentLang() || 'fr';
  }

  get activeLocale(): string {
    return getAppLocale(this.currentLang === 'en' ? 'en' : 'fr');
  }

  ngOnInit(): void {
    this.route.paramMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(params => {
      this.token = params.get('token') ?? '';
      this.load();
    });
  }

  private loadSub: import('rxjs').Subscription | null = null;

  load(): void {
    this.loadSub?.unsubscribe();
    this.portal = null;
    this.decidingCraId = null;
    if (!this.token) {
      this.loading = false;
      this.notFound = true;
      this.cdr.markForCheck();
      return;
    }
    this.loading = true;
    this.notFound = false;
    this.cdr.markForCheck();
    this.loadSub = this.api.openPublic(this.token).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: portal => {
        this.portal = portal;
        this.loading = false;
        this.cdr.markForCheck();
      },
      error: () => {
        this.loading = false;
        this.notFound = true;
        this.cdr.markForCheck();
      }
    });
  }

  switchLang(): void {
    this.translate.use(this.currentLang === 'fr' ? 'en' : 'fr');
    this.cdr.markForCheck();
  }

  printPage(): void {
    globalThis.print?.();
  }

  downloadCra(reportId: number): void {
    const key = `cra:${reportId}`;
    if (this.downloadingKey === key) { return; }
    this.downloadingKey = key;
    this.cdr.markForCheck();
    this.api.downloadPublicCraPdf(this.token, reportId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => {
        this.downloadingKey = null;
        saveBlob(blob, `cra-${reportId}.pdf`);
        this.cdr.markForCheck();
      },
      error: () => {
        this.downloadingKey = null;
        this.notifications.error('common.downloadError');
        this.cdr.markForCheck();
      }
    });
  }

  submitDecision(reportId: number, approved: boolean): void {
    if (this.deciding || !this.validatorName.trim() || (!approved && !this.decisionComment.trim())) {
      return;
    }
    this.deciding = true;
    this.cdr.markForCheck();
    this.api.decidePublicCra(this.token, reportId, approved, this.validatorName.trim(), this.decisionComment.trim())
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.deciding = false;
          this.decidingCraId = null;
          this.decisionComment = '';
          this.notifications.success('missionPortal.public.decisionSaved');
          this.load();
        },
        error: () => {
          this.deciding = false;
          this.notifications.error('missionPortal.public.decisionError');
          this.cdr.markForCheck();
        }
      });
  }

  downloadInvoice(invoiceId: number, number: string): void {
    const key = `inv:${invoiceId}`;
    if (this.downloadingKey === key) { return; }
    this.downloadingKey = key;
    this.cdr.markForCheck();
    this.api.downloadPublicInvoicePdf(this.token, invoiceId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => {
        this.downloadingKey = null;
        saveBlob(blob, `invoice-${number}.pdf`);
        this.cdr.markForCheck();
      },
      error: () => {
        this.downloadingKey = null;
        this.notifications.error('common.downloadError');
        this.cdr.markForCheck();
      }
    });
  }

  downloadCompliance(docId: number, fileName: string): void {
    const key = `doc:${docId}`;
    if (this.downloadingKey === key) { return; }
    this.downloadingKey = key;
    this.cdr.markForCheck();
    this.api.downloadPublicComplianceDoc(this.token, docId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => {
        this.downloadingKey = null;
        saveBlob(blob, fileName);
        this.cdr.markForCheck();
      },
      error: () => {
        this.downloadingKey = null;
        this.notifications.error('common.downloadError');
        this.cdr.markForCheck();
      }
    });
  }

  poPercent(po: PublicMissionPortal['purchaseOrders'][number]): number {
    if (po.dayCeiling && po.dayCeiling > 0) {
      return Math.min(100, (po.workedDays / po.dayCeiling) * 100);
    }
    if (po.amountCeiling && po.amountCeiling > 0) {
      return Math.min(100, (po.consumedAmount / po.amountCeiling) * 100);
    }
    return 0;
  }
}
