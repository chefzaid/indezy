import { ChangeDetectionStrategy, Component, DestroyRef, Input, OnChanges, OnDestroy, OnInit, SimpleChanges, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { Subscription, catchError, of } from 'rxjs';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatSelectModule } from '@angular/material/select';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { CvProfile } from '../../../models/cv-profile.models';
import { ProjectAttachment } from '../../../models/project.models';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { ProjectAttachmentService } from '../../../services/project/project-attachment.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { saveBlob } from '../../../shared/utils/download-file';
import { AttachmentPreviewDialogComponent } from './attachment-preview-dialog.component';

/** The accepted files, for the file picker; the server checks their content. */
const ACCEPTED = '.pdf,.png,.jpg,.jpeg,.gif,.webp,.docx,.odt,.txt,.md';

/**
 * The files kept with an opportunity: attached one at a time (or via drag-and-drop), PDF and images shown in the page,
 * anything downloaded, renamed inline, and deleted after a confirmation.
 */
@Component({
  selector: 'app-project-attachments',
  imports: [DatePipe, FormsModule, MatButtonModule, MatFormFieldModule, MatIconModule, MatProgressBarModule, MatSelectModule, MatTooltipModule, TranslateModule],
  templateUrl: './project-attachments.component.html',
  styleUrls: ['./project-attachments.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ProjectAttachmentsComponent implements OnInit, OnChanges, OnDestroy {
  @Input({ required: true }) projectId!: number;

  private readonly cvProfileService = inject(CvProfileService, { optional: true });
  private readonly destroyRef = inject(DestroyRef);

  readonly accepted = ACCEPTED;
  attachments: ProjectAttachment[] = [];
  cvProfiles: CvProfile[] = [];
  selectedCvProfileId: number | null = null;
  uploading = false;
  dragOver = false;
  renamingId: number | null = null;
  renameValue = '';
  renaming = false;
  private listSub?: Subscription;
  private initialized = false;

  constructor(
    private readonly attachmentService: ProjectAttachmentService,
    private readonly notificationService: NotificationService,
    private readonly confirmDialog: ConfirmDialogService,
    private readonly translate: TranslateService,
    private readonly dialog: MatDialog
  ) {}

  ngOnInit(): void {
    this.initialized = true;
    this.load();
    this.cvProfileService?.list?.(true)?.pipe(catchError(() => of([] as CvProfile[])), takeUntilDestroyed(this.destroyRef)).subscribe(list => {
      this.cvProfiles = list.filter(p => !p.archived);
    });
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (this.initialized && changes['projectId'] && !changes['projectId'].firstChange) {
      this.renamingId = null;
      this.load();
    }
  }

  ngOnDestroy(): void {
    this.listSub?.unsubscribe();
  }

  private load(): void {
    this.listSub?.unsubscribe();
    this.attachments = [];
    this.listSub = this.attachmentService.list(this.projectId).subscribe({
      next: attachments => this.attachments = attachments,
      error: () => this.notificationService.error('projects.attachments.loadError')
    });
  }

  /** Attaches the picked file, checked for its size before it is sent. */
  upload(input: HTMLInputElement): void {
    const file = input.files?.[0];
    input.value = '';
    if (file) {
      this.uploadFile(file);
    }
  }

  onDragOver(event: DragEvent): void {
    event.preventDefault();
    this.dragOver = true;
  }

  onDragLeave(): void {
    this.dragOver = false;
  }

  onDrop(event: DragEvent): void {
    event.preventDefault();
    this.dragOver = false;
    const file = event.dataTransfer?.files?.[0];
    if (file) {
      this.uploadFile(file);
    }
  }

  private uploadFile(file: File): void {
    if (this.uploading) {
      return;
    }
    if (file.size > ProjectAttachmentService.MAX_BYTES) {
      this.notificationService.errorText(this.translate.instant('projects.attachments.tooLarge', { name: file.name }));
      return;
    }
    this.uploading = true;
    const upload$ = this.selectedCvProfileId !== null
      ? this.attachmentService.upload(this.projectId, file, this.selectedCvProfileId)
      : this.attachmentService.upload(this.projectId, file);
    upload$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: attachment => {
        this.uploading = false;
        this.selectedCvProfileId = null;
        this.attachments = [attachment, ...this.attachments];
        this.notificationService.success('projects.attachments.uploaded');
      },
      error: (error: HttpErrorResponse) => {
        this.uploading = false;
        if (error.status === 400) {
          this.notificationService.errorText(this.translate.instant('projects.attachments.refused', { name: file.name }));
        } else {
          this.notificationService.error(error.status === 409 ? 'projects.attachments.limit' : 'projects.attachments.uploadError');
        }
      }
    });
  }

  startRename(attachment: ProjectAttachment): void {
    this.renamingId = attachment.id;
    this.renameValue = attachment.fileName;
  }

  cancelRename(): void {
    this.renamingId = null;
    this.renameValue = '';
  }

  saveRename(attachment: ProjectAttachment): void {
    const next = this.renameValue.trim();
    if (!next || next === attachment.fileName || this.renaming) {
      this.cancelRename();
      return;
    }
    this.renaming = true;
    const req$ = attachment.version !== undefined
      ? this.attachmentService.rename(attachment.id, next, attachment.version)
      : this.attachmentService.rename(attachment.id, next);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: updated => {
        this.renaming = false;
        this.attachments = this.attachments.map(item => item.id === updated.id ? updated : item);
        this.cancelRename();
        this.notificationService.success('projects.attachments.renamed');
      },
      error: (error: unknown) => {
        this.renaming = false;
        if (error instanceof HttpErrorResponse && error.status === 409) {
          this.cancelRename();
          this.notificationService.error('errors.recordChangedMeanwhile');
          this.load();
          return;
        }
        this.notificationService.error('projects.attachments.renameError');
      }
    });
  }

  /** Shows a PDF or an image in the page, downloads anything else. */
  open(attachment: ProjectAttachment): void {
    this.attachmentService.content(attachment.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => {
        if (attachment.inline) {
          this.dialog.open(AttachmentPreviewDialogComponent, {
            data: { fileName: attachment.fileName, contentType: attachment.contentType, blob }, width: '920px', maxWidth: '95vw'
          });
        } else {
          saveBlob(blob, attachment.fileName);
        }
      },
      error: () => this.notificationService.error('projects.attachments.openError')
    });
  }

  download(attachment: ProjectAttachment): void {
    this.attachmentService.content(attachment.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => saveBlob(blob, attachment.fileName),
      error: () => this.notificationService.error('projects.attachments.openError')
    });
  }

  readonly deletingAttachmentIds = new Set<number>();

  remove(attachment: ProjectAttachment): void {
    if (this.deletingAttachmentIds.has(attachment.id)) {
      return;
    }
    this.confirmDialog.confirm({
      messageKey: 'projects.attachments.deleteConfirm', messageParams: { name: attachment.fileName }, danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.deletingAttachmentIds.has(attachment.id)) {
        return;
      }
      this.deletingAttachmentIds.add(attachment.id);
      this.attachmentService.delete(attachment.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.deletingAttachmentIds.delete(attachment.id);
          this.attachments = this.attachments.filter(item => item.id !== attachment.id);
          this.notificationService.success('projects.attachments.deleted');
        },
        error: () => {
          this.deletingAttachmentIds.delete(attachment.id);
          this.notificationService.error('projects.attachments.deleteError');
        }
      });
    });
  }

  icon(attachment: ProjectAttachment): string {
    return attachment.contentType === 'application/pdf' ? 'picture_as_pdf' :
      attachment.contentType.startsWith('image/') ? 'image' : 'description';
  }

  /** A size as people read it: bytes, KB or MB. */
  size(bytes: number): string {
    return bytes < 1024 ? `${bytes} B` : bytes < 1024 * 1024 ? `${Math.round(bytes / 1024)} KB` : `${(bytes / 1024 / 1024).toFixed(1)} MB`;
  }
}
