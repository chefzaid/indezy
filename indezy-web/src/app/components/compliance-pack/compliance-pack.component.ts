import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject } from '@angular/core';
import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute } from '@angular/router';
import { Subscription } from 'rxjs';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { currentLanguage, getAppLocale } from '../../shared/locale/app-locale';

import { PublicComplianceDocument, PublicCompliancePack } from '../../models';
import { ComplianceService } from '../../services/compliance/compliance.service';
import { NotificationService } from '../../services/notification/notification.service';
import { PublicPageHeaderComponent } from '../../shared/components/public-page-header/public-page-header.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { saveBlob } from '../../shared/utils/download-file';

/**
 * The page an ESN opens from a shared documents link, without an account: who shares them, until when, and each
 * document to download. The token comes after the # of the link, so it never reaches a server log.
 */
@Component({
  selector: 'app-compliance-pack',
  imports: [DatePipe, MatButtonModule, MatCardModule, MatIconModule, MatProgressSpinnerModule, TranslateModule, PublicPageHeaderComponent,
    LoadFailedComponent],
  templateUrl: './compliance-pack.component.html',
  styleUrls: ['./compliance-pack.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class CompliancePackComponent implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly compliance = inject(ComplianceService);
  private readonly notifications = inject(NotificationService);
  private readonly translate = inject(TranslateService);
  private readonly destroyRef = inject(DestroyRef);

  get activeLocale(): string {
    return getAppLocale(currentLanguage(this.translate));
  }
  private loadSub?: Subscription;

  pack: PublicCompliancePack | null = null;
  loading = true;
  /** The link could not be read (offline, a server error), not that it leads nowhere: worth trying again. */
  failed = false;
  readonly downloading = new Set<number>();
  downloadingZip = false;
  private token = '';

  ngOnInit(): void {
    const applyFragment = (fragment: string | null): void => {
      const next = (fragment ?? '').trim();
      if (next === this.token && (this.pack || !this.loading)) {
        return;
      }
      this.token = next;
      this.pack = null;
      this.failed = false;
      this.loadSub?.unsubscribe();
      if (!this.token) {
        this.loading = false;
        return;
      }
      this.load();
    };
    if (this.route.fragment) {
      this.route.fragment.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(applyFragment);
    } else {
      applyFragment(this.route.snapshot.fragment);
    }
  }

  load(): void {
    this.loading = true;
    this.failed = false;
    this.loadSub?.unsubscribe();
    this.loadSub = this.compliance.publicPack(this.token).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: pack => {
        this.pack = pack;
        this.loading = false;
      },
      error: (error: HttpErrorResponse) => {
        this.failed = error.status !== 404;
        this.loading = false;
      }
    });
  }

  download(document: PublicComplianceDocument): void {
    if (this.downloading.has(document.id)) {
      return;
    }
    this.downloading.add(document.id);
    this.compliance.publicDocument(this.token, document.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => {
        this.downloading.delete(document.id);
        saveBlob(blob, document.fileName);
      },
      error: () => {
        this.downloading.delete(document.id);
        this.notifications.error('compliance.pack.downloadError');
      }
    });
  }

  downloadAll(): void {
    if (this.downloadingZip || !this.pack?.documents.length) {
      return;
    }
    this.downloadingZip = true;
    this.compliance.publicZip(this.token).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => {
        this.downloadingZip = false;
        saveBlob(blob, 'compliance-pack.zip');
      },
      error: () => {
        this.downloadingZip = false;
        this.notifications.error('compliance.pack.downloadError');
      }
    });
  }

  formatSize(bytes?: number): string {
    if (!bytes || bytes <= 0) {
      return '';
    }
    if (bytes < 1024) {
      return `${bytes} B`;
    }
    if (bytes < 1024 * 1024) {
      return `${Math.round(bytes / 1024)} KB`;
    }
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  }
}
