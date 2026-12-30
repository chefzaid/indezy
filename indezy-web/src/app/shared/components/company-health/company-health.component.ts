import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, Input, OnChanges, SimpleChanges, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe } from '@angular/common';
import { Subscription } from 'rxjs';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule } from '@ngx-translate/core';
import { CompanyHealth } from '../../../models/client.models';
import { ClientService } from '../../../services/client/client.service';

/** Warns that a client or an ESN has closed, or is under insolvency proceedings; optionally shows verified/unchecked status with refresh. */
@Component({
  selector: 'app-company-health',
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [DatePipe, MatButtonModule, MatIconModule, MatTooltipModule, TranslateModule],
  template: `
    @if (health?.closed || health?.procedure) {
      <p class="warning" role="note" data-company-health>
        <mat-icon aria-hidden="true">report</mat-icon>
        <span>
          @if (health!.closed) {
            {{ 'clients.health.closed' | translate:{ name: name } }}
          }
          @if (health!.procedure) {
            {{ 'clients.health.procedure' | translate:{ name: name, procedure: ('clients.health.procedures.' + health!.procedure | translate) } }}
            @if (health!.procedureOn) {
              {{ 'clients.health.announcedOn' | translate:{ date: (health!.procedureOn | date:'longDate') } }}
            }
          }
        </span>
        @if (showStatus) {
          <button mat-icon-button type="button" class="refresh" [disabled]="loading" (click)="refresh()"
            [matTooltip]="'clients.health.refresh' | translate" [attr.aria-label]="'clients.health.refresh' | translate">
            <mat-icon aria-hidden="true">refresh</mat-icon>
          </button>
        }
      </p>
    } @else if (showStatus && health) {
      <p class="status" [class.ok]="health.checked" role="note" data-company-health-status>
        <mat-icon aria-hidden="true">{{ health.checked ? 'verified_user' : 'help_outline' }}</mat-icon>
        <span>{{ (health.checked ? 'clients.health.verified' : 'clients.health.unchecked') | translate }}</span>
        <button mat-icon-button type="button" class="refresh" [disabled]="loading" (click)="refresh()"
          [matTooltip]="'clients.health.refresh' | translate" [attr.aria-label]="'clients.health.refresh' | translate">
          <mat-icon aria-hidden="true">refresh</mat-icon>
        </button>
      </p>
    }
  `,
  styles: `
    .warning {
      display: flex; gap: 8px; align-items: flex-start; margin: 12px 0 0; padding: 8px 12px; border-radius: 8px;
      background: var(--app-chip-danger-bg); color: var(--app-chip-danger-text);
    }
    .warning mat-icon { color: var(--app-danger); flex-shrink: 0; }
    .status {
      display: inline-flex; gap: 6px; align-items: center; margin: 8px 0 0; font-size: 0.85rem;
      color: var(--app-text-muted);
    }
    .status.ok mat-icon { color: var(--app-positive); font-size: 18px; width: 18px; height: 18px; }
    .status:not(.ok) mat-icon { color: var(--app-text-muted); font-size: 18px; width: 18px; height: 18px; }
    .refresh { width: 32px; height: 32px; padding: 4px; margin-left: auto; }
    .refresh mat-icon { font-size: 18px; width: 18px; height: 18px; color: inherit; }
  `
})
export class CompanyHealthComponent implements OnChanges {
  private readonly clients = inject(ClientService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;

  @Input({ required: true }) clientId!: number;
  @Input() name = '';
  @Input() showStatus = false;

  health: CompanyHealth | null = null;
  loading = false;

  ngOnChanges(changes: SimpleChanges): void {
    if (!changes['clientId']) {
      return;
    }
    this.health = null;
    this.fetch(false);
  }

  refresh(): void {
    if (!this.loading) {
      this.fetch(true);
    }
  }

  private fetch(refresh: boolean): void {
    this.loadSub?.unsubscribe();
    this.loading = true;
    const call = refresh ? this.clients.getHealth(this.clientId, true) : this.clients.getHealth(this.clientId);
    this.loadSub = call.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: health => {
        this.health = health;
        this.loading = false;
        this.changes.markForCheck();
      },
      error: () => {
        this.health = null;
        this.loading = false;
        this.changes.markForCheck();
      }
    });
  }
}
