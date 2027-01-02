import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, EventEmitter, Input, OnDestroy, Output, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { TranslateModule } from '@ngx-translate/core';
import { Subscription } from 'rxjs';
import { BillingIdentity } from '../../../models';
import { BillingService } from '../../../services/billing/billing.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { saveBlob } from '../../../shared/utils/download-file';

/**
 * Manages uploaded billing document assets (logo, letterhead PDF, custom font, and quote CGV PDF)
 * including ObjectURL lifecycle cleanup, validation, confirmations, and version propagation back to
 * {@link ProfileBillingComponent}.
 */
@Component({
  selector: 'app-billing-assets-section',
  imports: [MatButtonModule, MatIconModule, TranslateModule],
  templateUrl: './billing-assets-section.component.html',
  styleUrls: ['./profile-billing.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class BillingAssetsSectionComponent implements OnDestroy {
  private readonly billing = inject(BillingService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly destroyRef = inject(DestroyRef);

  @Input() version?: number;
  @Input() busy = false;
  @Output() readonly versionChanged = new EventEmitter<number | undefined>();
  @Output() readonly fontChanged = new EventEmitter<'SANS' | 'SERIF' | 'CUSTOM'>();
  @Output() readonly reloadRequested = new EventEmitter<void>();

  logoUrl: string | null = null;
  logoId: number | null = null;
  uploadingLogo = false;
  termsFileId: number | null = null;
  fontFamily: string | null = null;
  uploadingFont = false;
  letterheadId: number | null = null;
  uploadingTermsFile = false;
  uploadingLetterhead = false;
  removingFile = false;

  /** True while any Freelance/BillingIdentity mutation is in flight, preventing concurrent self-409s. */
  get assetBusy(): boolean {
    return this.busy || this.uploadingLogo || this.uploadingTermsFile || this.uploadingLetterhead || this.uploadingFont || this.removingFile;
  }

  private logoSub?: Subscription;
  private destroyed = false;

  ngOnDestroy(): void {
    this.destroyed = true;
    this.logoSub?.unsubscribe();
    this.revokeLogo();
  }

  /** Syncs displayed asset IDs and triggers logo preview loading from a freshly fetched billing identity. */
  syncFromIdentity(identity: BillingIdentity): void {
    this.termsFileId = identity.quoteTermsFileId ?? null;
    this.fontFamily = identity.fontFamily ?? null;
    this.letterheadId = identity.letterheadId ?? null;
    this.showLogo(identity.logoId ?? null);
  }

  uploadLogo(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (!file || this.assetBusy) {
      return;
    }
    if (file.size > 2 * 1024 * 1024 || !/^image\/(png|jpeg)$/.test(file.type)) {
      this.notifications.error('profile.billing.logoRefused');
      return;
    }
    this.uploadingLogo = true;
    (this.version !== undefined ? this.billing.uploadLogo(file, this.version) : this.billing.uploadLogo(file))
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: identity => {
        this.uploadingLogo = false;
        this.showLogo(identity.logoId ?? null);
        this.versionChanged.emit(identity.version);
        this.notifications.success('profile.billing.logoSaved');
      },
      error: (error: unknown) => {
        this.uploadingLogo = false;
        this.handleAssetError(error, 'profile.billing.logoRefused');
      }
    });
  }

  removeLogo(): void {
    if (this.assetBusy) {
      return;
    }
    this.removeConfirmed(() => {
      if (this.assetBusy) {
        return;
      }
      this.removingFile = true;
      (this.version !== undefined ? this.billing.removeLogo(this.version) : this.billing.removeLogo())
        .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: identity => {
          this.removingFile = false;
          this.versionChanged.emit(identity?.version);
          this.showLogo(null);
        },
        error: (error: unknown) => {
          this.removingFile = false;
          this.handleAssetError(error, 'common.deleteError');
        }
      });
    });
  }

  uploadTermsFile(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (!file || this.assetBusy) {
      return;
    }
    if (file.size > 5 * 1024 * 1024 || file.type !== 'application/pdf') {
      this.notifications.error('profile.billing.termsFileRefused');
      return;
    }
    this.uploadingTermsFile = true;
    (this.version !== undefined ? this.billing.uploadTermsFile(file, this.version) : this.billing.uploadTermsFile(file))
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: identity => {
        this.uploadingTermsFile = false;
        this.termsFileId = identity.quoteTermsFileId ?? null;
        this.versionChanged.emit(identity.version);
        this.notifications.success('profile.billing.termsFileSaved');
      },
      error: (error: unknown) => {
        this.uploadingTermsFile = false;
        this.handleAssetError(error, 'profile.billing.termsFileRefused');
      }
    });
  }

  openTermsFile(): void {
    if (this.termsFileId === null) {
      return;
    }
    this.billing.termsFile(this.termsFileId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => saveBlob(blob, 'cgv.pdf'),
      error: () => this.notifications.error('profile.billing.loadError')
    });
  }

  removeTermsFile(): void {
    if (this.assetBusy) {
      return;
    }
    this.removeConfirmed(() => {
      if (this.assetBusy) {
        return;
      }
      this.removingFile = true;
      (this.version !== undefined ? this.billing.removeTermsFile(this.version) : this.billing.removeTermsFile())
        .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: identity => {
          this.removingFile = false;
          this.termsFileId = null;
          this.versionChanged.emit(identity?.version);
        },
        error: (error: unknown) => {
          this.removingFile = false;
          this.handleAssetError(error, 'common.deleteError');
        }
      });
    });
  }

  uploadLetterhead(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (!file || this.assetBusy) {
      return;
    }
    if (file.size > 5 * 1024 * 1024 || file.type !== 'application/pdf') {
      this.notifications.error('profile.billing.letterheadRefused');
      return;
    }
    this.uploadingLetterhead = true;
    (this.version !== undefined ? this.billing.uploadLetterhead(file, this.version) : this.billing.uploadLetterhead(file))
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: identity => {
        this.uploadingLetterhead = false;
        this.letterheadId = identity.letterheadId ?? null;
        this.versionChanged.emit(identity.version);
        this.notifications.success('profile.billing.letterheadSaved');
      },
      error: (error: HttpErrorResponse) => {
        this.uploadingLetterhead = false;
        if (error.status === 409) {
          this.handleAssetError(error, 'profile.billing.letterheadRefused');
          return;
        }
        const reason = error.status === 400 ? (error.error as { message?: string } | null)?.message ?? '' : '';
        this.notifications.error(/A4/.test(reason) ? 'profile.billing.letterheadSize' : /embed/.test(reason) ? 'profile.billing.letterheadFonts' :
          /one or two/.test(reason) ? 'profile.billing.letterheadPages' : 'profile.billing.letterheadRefused');
      }
    });
  }

  openLetterhead(): void {
    if (this.letterheadId === null) {
      return;
    }
    this.billing.letterhead(this.letterheadId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => saveBlob(blob, 'papier-en-tete.pdf'),
      error: () => this.notifications.error('profile.billing.loadError')
    });
  }

  removeLetterhead(): void {
    if (this.assetBusy) {
      return;
    }
    this.removeConfirmed(() => {
      if (this.assetBusy) {
        return;
      }
      this.removingFile = true;
      (this.version !== undefined ? this.billing.removeLetterhead(this.version) : this.billing.removeLetterhead())
        .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: identity => {
          this.removingFile = false;
          this.letterheadId = null;
          this.versionChanged.emit(identity?.version);
        },
        error: (error: unknown) => {
          this.removingFile = false;
          this.handleAssetError(error, 'common.deleteError');
        }
      });
    });
  }

  /** Uploads the font chosen: one TrueType file, or two when the bold face comes with it (the one named bold). */
  uploadFont(event: Event): void {
    const input = event.target as HTMLInputElement;
    const files = [...(input.files ?? [])];
    input.value = '';
    if (!files.length || this.assetBusy) {
      return;
    }
    if (files.length > 2 || files.some(file => file.size > 5 * 1024 * 1024 || !/\.(ttf|otf)$/i.test(file.name))) {
      this.notifications.error('profile.billing.fontRefused');
      return;
    }
    const bold = files.length === 2 ? files.find(file => /bold|gras/i.test(file.name)) ?? files[1] : null;
    const regular = files.find(file => file !== bold) ?? files[0];
    this.uploadingFont = true;
    (this.version !== undefined ? this.billing.uploadFont(regular, bold, this.version) : this.billing.uploadFont(regular, bold))
      .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: identity => {
        this.uploadingFont = false;
        this.fontFamily = identity.fontFamily ?? null;
        this.letterheadId = identity.letterheadId ?? null;
        this.versionChanged.emit(identity.version);
        this.fontChanged.emit(identity.font ?? 'CUSTOM');
        this.notifications.success('profile.billing.fontSaved', undefined, { family: this.fontFamily });
      },
      error: (error: HttpErrorResponse) => {
        this.uploadingFont = false;
        if (error.status === 409) {
          this.handleAssetError(error, 'profile.billing.fontRefused');
          return;
        }
        const reason = error.status === 400 ? (error.error as { message?: string } | null)?.message ?? '' : '';
        this.notifications.error(/licen[cs]e/i.test(reason) ? 'profile.billing.fontLicence' : /CFF/.test(reason) ? 'profile.billing.fontCff' :
          /lacks letters/.test(reason) ? 'profile.billing.fontLetters' : 'profile.billing.fontRefused');
      }
    });
  }

  removeFont(): void {
    if (this.assetBusy) {
      return;
    }
    this.removeConfirmed(() => {
      if (this.assetBusy) {
        return;
      }
      this.removingFile = true;
      (this.version !== undefined ? this.billing.removeFont(this.version) : this.billing.removeFont())
        .pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: identity => {
          this.removingFile = false;
          this.fontFamily = null;
          this.versionChanged.emit(identity?.version);
          this.fontChanged.emit(identity.font ?? 'SANS');
        },
        error: (error: unknown) => {
          this.removingFile = false;
          this.handleAssetError(error, 'common.deleteError');
        }
      });
    });
  }

  private handleAssetError(error: unknown, fallbackKey: string): void {
    if ((error as { status?: number } | null)?.status === 409) {
      this.notifications.error('errors.recordChangedMeanwhile');
      this.reloadRequested.emit();
    } else {
      this.notifications.error(fallbackKey);
    }
  }

  private removeConfirmed(remove: () => void): void {
    this.confirm.confirm({ messageKey: 'profile.billing.removeFileConfirm', confirmKey: 'profile.billing.logoRemove', danger: true })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(confirmed => {
        if (confirmed) {
          remove();
        }
      });
  }

  showLogo(id: number | null): void {
    if (id === this.logoId) {
      return;
    }
    this.logoId = id;
    this.logoSub?.unsubscribe();
    this.revokeLogo();
    if (id !== null) {
      this.logoSub = this.billing.logo(id).subscribe({
        next: blob => {
          if (this.destroyed) {
            return;
          }
          this.revokeLogo();
          this.logoUrl = URL.createObjectURL(blob);
        },
        error: () => undefined
      });
    }
  }

  private revokeLogo(): void {
    if (this.logoUrl) {
      URL.revokeObjectURL(this.logoUrl);
      this.logoUrl = null;
    }
  }
}
