import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, Input, OnChanges, SimpleChanges, inject } from '@angular/core';
import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { TranslateModule } from '@ngx-translate/core';
import { MissionPortalLink, ProjectDto } from '../../../models';
import { MissionPortalService } from '../../../services/mission-portal/mission-portal.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';

@Component({
  selector: 'app-mission-portal-card',
  imports: [
    DatePipe,
    FormsModule,
    MatButtonModule,
    MatCardModule,
    MatCheckboxModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    TranslateModule
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mat-card class="portal-card" data-mission-portal-card>
      <mat-card-header>
        <mat-card-title>
          <mat-icon aria-hidden="true">hub</mat-icon>
          {{ 'missionPortal.card.title' | translate }}
        </mat-card-title>
        <mat-card-subtitle>{{ 'missionPortal.card.subtitle' | translate }}</mat-card-subtitle>
      </mat-card-header>
      <mat-card-content>
        @if (revealedUrl) {
          <div class="revealed-box" role="status" data-portal-revealed-url>
            <p><strong>{{ 'missionPortal.card.copyOnce' | translate }}</strong></p>
            <div class="url-row">
              <code>{{ revealedUrl }}</code>
              <button mat-stroked-button type="button" (click)="copyUrl(revealedUrl)">
                <mat-icon>content_copy</mat-icon>{{ 'common.copy' | translate }}
              </button>
            </div>
          </div>
        }

        <div class="create-form">
          <div class="field-row">
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>{{ 'missionPortal.card.label' | translate }}</mat-label>
              <input matInput type="text" maxlength="120" [(ngModel)]="newLabel" autocomplete="off" data-portal-label>
            </mat-form-field>
            <mat-form-field appearance="outline" subscriptSizing="dynamic">
              <mat-label>{{ 'missionPortal.card.recipientEmail' | translate }}</mat-label>
              <input matInput type="email" maxlength="190" [(ngModel)]="recipientEmail" autocomplete="off">
            </mat-form-field>
          </div>
          <div class="toggles-row">
            <mat-checkbox [(ngModel)]="showCras">{{ 'missionPortal.modules.cras' | translate }}</mat-checkbox>
            <mat-checkbox [(ngModel)]="showInvoices">{{ 'missionPortal.modules.invoices' | translate }}</mat-checkbox>
            <mat-checkbox [(ngModel)]="showPurchaseOrders">{{ 'missionPortal.modules.purchaseOrders' | translate }}</mat-checkbox>
            <mat-checkbox [(ngModel)]="showCompliancePack">{{ 'missionPortal.modules.compliance' | translate }}</mat-checkbox>
            <mat-checkbox [(ngModel)]="allowTestimonial">{{ 'missionPortal.modules.testimonial' | translate }}</mat-checkbox>
          </div>
          <div class="actions-row">
            <mat-checkbox [(ngModel)]="sendEmail" [disabled]="!recipientEmail.trim()">{{ 'missionPortal.card.sendByEmail' | translate }}</mat-checkbox>
            <button mat-flat-button color="primary" type="button" (click)="createLink()" [disabled]="creating || !newLabel.trim()" data-portal-create>
              <mat-icon>add_link</mat-icon>{{ 'missionPortal.card.create' | translate }}
            </button>
          </div>
        </div>

        @if (links.length) {
          <ul class="links-list" data-portal-links-list>
            @for (link of links; track link.id) {
              <li [class.revoked]="!link.active">
                <div class="l-info">
                  <strong>{{ link.label }}</strong>
                  <span class="meta">
                    {{ (link.active ? 'missionPortal.card.active' : 'missionPortal.card.revoked') | translate }}
                    · {{ 'missionPortal.card.opens' | translate: { count: link.openCount } }}
                    @if (link.lastOpenedAt) { · {{ link.lastOpenedAt | date:'shortDate' }} }
                  </span>
                </div>
                <div class="l-toggles">
                  <mat-checkbox [checked]="link.showCras" [disabled]="!link.active || busyLinkIds.has(link.id)" (change)="toggle(link, 'showCras', $event.checked)">CRA</mat-checkbox>
                  <mat-checkbox [checked]="link.showInvoices" [disabled]="!link.active || busyLinkIds.has(link.id)" (change)="toggle(link, 'showInvoices', $event.checked)">{{ 'missionPortal.modules.invoices' | translate }}</mat-checkbox>
                  <mat-checkbox [checked]="link.showPurchaseOrders" [disabled]="!link.active || busyLinkIds.has(link.id)" (change)="toggle(link, 'showPurchaseOrders', $event.checked)">PO</mat-checkbox>
                  <mat-checkbox [checked]="link.showCompliancePack" [disabled]="!link.active || busyLinkIds.has(link.id)" (change)="toggle(link, 'showCompliancePack', $event.checked)">{{ 'missionPortal.modules.compliance' | translate }}</mat-checkbox>
                </div>
                <div class="l-actions">
                  @if (link.active) {
                    <button mat-stroked-button type="button" [disabled]="busyLinkIds.has(link.id)" (click)="rotateLink(link)">{{ 'missionPortal.card.rotate' | translate }}</button>
                    <button mat-button color="warn" type="button" [disabled]="busyLinkIds.has(link.id)" (click)="revokeLink(link)">{{ 'missionPortal.card.revoke' | translate }}</button>
                  }
                </div>
              </li>
            }
          </ul>
        }
      </mat-card-content>
    </mat-card>
  `,
  styles: [`
    mat-card-title { display: flex; align-items: center; gap: 8px; }
    .revealed-box { padding: 10px 12px; border-radius: 8px; background: rgba(16,185,129,0.14); margin-bottom: 12px; }
    .revealed-box p { margin: 0 0 6px; font-size: 0.875rem; }
    .url-row { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
    .url-row code { word-break: break-all; font-size: 0.8125rem; }
    .create-form { display: flex; flex-direction: column; gap: 10px; margin-bottom: 14px; }
    .field-row { display: grid; grid-template-columns: repeat(auto-fit, minmax(180px, 1fr)); gap: 10px; }
    .toggles-row, .actions-row { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; justify-content: space-between; }
    .links-list { margin: 0; padding: 0; list-style: none; display: flex; flex-direction: column; gap: 10px; }
    .links-list li { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 10px; padding: 10px; border-radius: 8px; background: var(--app-chip-neutral-bg); }
    .links-list li.revoked { opacity: 0.6; }
    .meta { display: block; font-size: 0.75rem; opacity: 0.75; }
    .l-toggles, .l-actions { display: flex; flex-wrap: wrap; gap: 6px; align-items: center; }
  `]
})
export class MissionPortalCardComponent implements OnChanges {
  @Input({ required: true }) project!: ProjectDto;

  private readonly api = inject(MissionPortalService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly cdr = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  links: MissionPortalLink[] = [];
  creating = false;
  readonly busyLinkIds = new Set<number>();
  revealedUrl: string | null = null;

  newLabel = '';
  recipientEmail = '';
  showCras = true;
  showInvoices = true;
  showPurchaseOrders = true;
  showCompliancePack = true;
  allowTestimonial = true;
  sendEmail = false;

  private lastProjectId: number | null = null;
  private loadSub: import('rxjs').Subscription | null = null;

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['project']) {
      const nextId = this.project?.id ?? null;
      if (nextId !== this.lastProjectId) {
        this.lastProjectId = nextId;
        this.loadSub?.unsubscribe();
        this.revealedUrl = null;
        this.links = [];
        this.newLabel = '';
        this.recipientEmail = '';
        this.sendEmail = false;
      }
      if (this.project?.id) {
        this.showInvoices = !this.project.middlemanId;
        this.load();
      }
    }
  }

  load(): void {
    if (!this.project?.id) {
      return;
    }
    const id = this.project.id;
    this.loadSub?.unsubscribe();
    this.loadSub = this.api.list(id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: list => {
        if (this.project?.id === id) {
          this.links = list;
          this.cdr.markForCheck();
        }
      },
      error: () => undefined
    });
  }

  createLink(): void {
    if (this.creating || !this.project?.id || !this.newLabel.trim()) {
      return;
    }
    this.creating = true;
    this.cdr.markForCheck();
    this.api.create(this.project.id, {
      label: this.newLabel.trim(),
      recipientEmail: this.recipientEmail.trim() || null,
      showCras: this.showCras,
      showInvoices: this.showInvoices,
      showPurchaseOrders: this.showPurchaseOrders,
      showCompliancePack: this.showCompliancePack,
      allowTestimonial: this.allowTestimonial,
      sendEmail: this.sendEmail && !!this.recipientEmail.trim()
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: created => {
        this.creating = false;
        this.newLabel = '';
        this.recipientEmail = '';
        this.sendEmail = false;
        this.revealedUrl = this.buildPublicUrl(created.token);
        this.notifications.success('missionPortal.card.created');
        this.cdr.markForCheck();
        this.load();
      },
      error: () => {
        this.creating = false;
        this.notifications.error('missionPortal.card.createError');
        this.cdr.markForCheck();
      }
    });
  }

  toggle(link: MissionPortalLink, field: 'showCras' | 'showInvoices' | 'showPurchaseOrders' | 'showCompliancePack', value: boolean): void {
    if (!this.project?.id || this.busyLinkIds.has(link.id)) {
      return;
    }
    this.busyLinkIds.add(link.id);
    this.cdr.markForCheck();
    this.api.patch(this.project.id, link.id, { [field]: value, version: link.version }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.busyLinkIds.delete(link.id);
        this.cdr.markForCheck();
        this.load();
      },
      error: (error: { status?: number }) => {
        this.busyLinkIds.delete(link.id);
        if (error?.status === 409) {
          this.notifications.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe(() => this.load());
        } else {
          this.notifications.error('missionPortal.card.updateError');
        }
        this.cdr.markForCheck();
        this.load();
      }
    });
  }

  rotateLink(link: MissionPortalLink): void {
    if (!this.project?.id || this.busyLinkIds.has(link.id)) {
      return;
    }
    this.confirm.confirm({
      messageKey: 'missionPortal.card.rotateConfirm',
      confirmKey: 'missionPortal.card.rotate',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || !this.project?.id || this.busyLinkIds.has(link.id)) {
        return;
      }
      this.busyLinkIds.add(link.id);
      this.cdr.markForCheck();
      const req$ = link.version !== undefined
        ? this.api.rotate(this.project.id, link.id, link.version)
        : this.api.rotate(this.project.id, link.id);
      req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: rotated => {
          this.busyLinkIds.delete(link.id);
          this.revealedUrl = this.buildPublicUrl(rotated.token);
          this.notifications.success('missionPortal.card.rotated');
          this.load();
        },
        error: (error: unknown) => {
          this.busyLinkIds.delete(link.id);
          if (error instanceof HttpErrorResponse && error.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.cdr.markForCheck();
            this.load();
            return;
          }
          this.notifications.error('missionPortal.card.updateError');
          this.cdr.markForCheck();
        }
      });
    });
  }

  revokeLink(link: MissionPortalLink): void {
    if (!this.project?.id || this.busyLinkIds.has(link.id)) {
      return;
    }
    this.confirm.confirm({
      messageKey: 'missionPortal.card.revokeConfirm',
      confirmKey: 'missionPortal.card.revoke',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || !this.project?.id || this.busyLinkIds.has(link.id)) {
        return;
      }
      this.busyLinkIds.add(link.id);
      this.cdr.markForCheck();
      const req$ = link.version !== undefined
        ? this.api.revoke(this.project.id, link.id, link.version)
        : this.api.revoke(this.project.id, link.id);
      req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.busyLinkIds.delete(link.id);
          this.notifications.success('missionPortal.card.revokedSuccess');
          this.load();
        },
        error: (error: unknown) => {
          this.busyLinkIds.delete(link.id);
          if (error instanceof HttpErrorResponse && error.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.cdr.markForCheck();
            this.load();
            return;
          }
          this.notifications.error('missionPortal.card.updateError');
          this.cdr.markForCheck();
        }
      });
    });
  }

  copyUrl(url: string): void {
    void globalThis.navigator?.clipboard?.writeText(url);
    this.notifications.success('common.copied');
  }

  private buildPublicUrl(token: string): string {
    const origin = globalThis.location?.origin ?? '';
    return `${origin}/mission-portal/${token}`;
  }
}
