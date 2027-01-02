import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, HostListener, OnInit, ViewChild, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { FormBuilder, FormGroupDirective, FormsModule, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute, ParamMap } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subscription, catchError, concatMap, from, map, of, toArray } from 'rxjs';
import { SUPPORT_FILES_MAX, SUPPORT_FILE_MAX_BYTES, SUPPORT_KINDS, SupportAttachment, SupportKind, SupportRequest } from '../../models';
import { NotificationService } from '../../services/notification/notification.service';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { SupportService } from '../../services/support/support.service';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { PageHeaderComponent } from '../../shared/components/page-header/page-header.component';
import { LeavesUnsaved, warnIfUnsaved } from '../../shared/guards/unsaved-changes.guard';
import { currentLanguage } from '../../shared/locale/app-locale';
import { saveBlob } from '../../shared/utils/download-file';
import { trimmed } from '../../shared/utils/trimmed-email';
import { version as APP_VERSION } from '../../../../package.json';

/**
 * Support (`/support`, see docs/features.md#support-requests): a request to the Indezy team, with the technical context
 * shown before sending and sent unless unticked, up to three screenshots or PDFs, and the account's requests with their
 * answers and files. `?kind=` and `?error=` prefill a request, as the error toast's **Report** does.
 */
@Component({
  selector: 'app-support',
  imports: [DatePipe, FormsModule, ReactiveFormsModule, MatButtonModule, MatCardModule, MatCheckboxModule, MatFormFieldModule, MatIconModule, MatInputModule,
    MatProgressSpinnerModule, MatSelectModule, TranslateModule, LoadFailedComponent, PageHeaderComponent],
  templateUrl: './support.component.html',
  styleUrls: ['./support.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class SupportComponent implements OnInit, LeavesUnsaved {
  /** The form's directive, reset with it after a send so its emptied fields show no error. */
  @ViewChild('supportForm') private supportForm?: FormGroupDirective;

  hasUnsavedChanges(): boolean {
    const { subject, description } = this.form.getRawValue();
    return !this.sending && (subject.trim().length > 0 || description.trim().length > 0 || this.files.length > 0);
  }

  @HostListener('window:beforeunload', ['$event'])
  warnBeforeUnload(event: BeforeUnloadEvent): void {
    warnIfUnsaved(this, event);
  }

  private readonly support = inject(SupportService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly translate = inject(TranslateService);
  private readonly route = inject(ActivatedRoute);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);

  readonly kinds = SUPPORT_KINDS;
  readonly maxFiles = SUPPORT_FILES_MAX;
  readonly form = inject(FormBuilder).nonNullable.group({
    kind: ['PROBLEM' as SupportKind, Validators.required],
    subject: ['', [trimmed(Validators.required), Validators.maxLength(150)]],
    description: ['', [trimmed(Validators.required), Validators.maxLength(5000)]],
    sendContext: [true]
  });
  requests: SupportRequest[] = [];
  loading = true;
  loadFailed = false;
  /** The screenshots or PDFs chosen to go with the request. */
  files: File[] = [];
  sending = false;
  /** Draft follow-up reply text keyed by request id. */
  replyDrafts: Record<number, string> = {};
  replying = new Set<number>();
  resolving = new Set<number>();
  readonly downloadingIds = new Set<number>();
  /** Technical context shown before sending (rebuilt on param/language changes, not every CD cycle). */
  context = '';
  private pageParam: string | null = null;
  private error: string | null = null;
  private loadSub?: Subscription;

  ngOnInit(): void {
    this.applyQueryParams(this.route.snapshot?.queryParamMap);
    this.route.queryParamMap?.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(params => {
      this.applyQueryParams(params);
      this.changes.markForCheck();
    });
    this.route.fragment?.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(fragment => {
      if (fragment) {
        this.scrollToFragment(fragment);
      }
    });
    this.translate.onLangChange.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => {
      this.refreshContext();
      this.changes.markForCheck();
    });
    this.load();
  }

  private applyQueryParams(params: ParamMap | undefined): void {
    if (!params) {
      this.refreshContext();
      return;
    }
    const kind = params.get('kind') as SupportKind | null;
    if (kind && SUPPORT_KINDS.includes(kind)) {
      this.form.patchValue({ kind });
    }
    this.pageParam = params.get('page');
    this.error = params.get('error')?.slice(0, 300) ?? null;
    this.refreshContext();
  }

  private refreshContext(): void {
    const page = this.pageParam ?? document.referrer.replace(location.origin, '');
    const lang = currentLanguage(this.translate);
    this.context = [
      `${this.translate.instant('support.context.page')}: ${page || '/support'}`,
      `${this.translate.instant('support.context.version')}: ${APP_VERSION}`,
      `${this.translate.instant('support.context.browser')}: ${navigator.userAgent}`,
      `${this.translate.instant('support.context.screen')}: ${window.innerWidth}×${window.innerHeight}`,
      `${this.translate.instant('support.context.language')}: ${lang}`,
      ...(this.error ? [`${this.translate.instant('support.context.error')}: ${this.error}`] : [])
    ].join('\n');
  }

  private scrollToFragment(id: string): void {
    setTimeout(() => {
      const target = document.getElementById(id);
      if (target) {
        const reduced = globalThis.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
        target.scrollIntoView({ behavior: reduced ? 'auto' : 'smooth', block: 'start' });
      }
    });
  }

  send(): void {
    if (this.form.invalid || this.sending) {
      this.form.markAllAsTouched();
      return;
    }
    const value = this.form.getRawValue();
    const files = this.files;
    this.sending = true;
    this.support.send({ kind: value.kind, subject: value.subject.trim(), description: value.description.trim(),
      context: value.sendContext ? this.context.slice(0, 2000) : null }).pipe(
      // The request goes first, then its files one by one; a file refused leaves the request sent.
      concatMap(request => from(files).pipe(
        concatMap(file => this.support.attach(request.id, file).pipe(catchError(() => {
          this.notifications.error('support.fileError', 6000, { name: file.name });
          return of(null);
        }))),
        toArray(),
        map(added => ({ ...request, attachments: added.filter((attachment): attachment is SupportAttachment => attachment !== null) })))),
      takeUntilDestroyed(this.destroyRef)
    )
      .subscribe({
      next: request => {
        this.sending = false;
        this.requests = [request, ...this.requests];
        this.files = [];
        this.resetAfterSubmit(this.supportForm, { kind: value.kind, subject: '', description: '', sendContext: true });
        this.notifications.success('support.sent');
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.sending = false;
        this.notifications.error(error.status === 409 ? 'support.dailyLimit' : 'support.sendError');
        this.changes.markForCheck();
      }
    });
  }

  /** Adds the chosen files, up to three non-empty files of 5 MB each, screenshots or PDFs; the others are said and left out. */
  choose(event: Event): void {
    const input = event.target as HTMLInputElement;
    for (const file of Array.from(input.files ?? [])) {
      if (this.files.length >= SUPPORT_FILES_MAX) {
        this.notifications.error('support.filesMax', 6000, { max: SUPPORT_FILES_MAX });
        break;
      }
      if (file.size === 0 || file.size > SUPPORT_FILE_MAX_BYTES || !/^(image\/(png|jpeg|gif|webp)|application\/pdf)$/.test(file.type)) {
        this.notifications.error('support.fileRefused', 6000, { name: file.name });
      } else {
        this.files = [...this.files, file];
      }
    }
    input.value = '';
  }

  remove(file: File): void {
    this.files = this.files.filter(chosen => chosen !== file);
  }

  download(attachment: SupportAttachment): void {
    if (this.downloadingIds.has(attachment.id)) {
      return;
    }
    this.downloadingIds.add(attachment.id);
    this.changes.markForCheck();
    this.support.file(attachment).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => {
        this.downloadingIds.delete(attachment.id);
        saveBlob(blob, attachment.fileName);
        this.changes.markForCheck();
      },
      error: () => {
        this.downloadingIds.delete(attachment.id);
        this.notifications.error('support.downloadError');
        this.changes.markForCheck();
      }
    });
  }

  sendReply(request: SupportRequest): void {
    const body = (this.replyDrafts[request.id] ?? '').trim();
    if (!body || this.replying.has(request.id)) {
      return;
    }
    this.replying.add(request.id);
    this.changes.markForCheck();
    const req$ = request.version !== undefined
      ? this.support.reply(request.id, body, request.version)
      : this.support.reply(request.id, body);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: updated => {
        this.replying.delete(request.id);
        this.replyDrafts[request.id] = '';
        this.requests = this.requests.map(item => item.id === updated.id ? updated : item);
        this.notifications.success('support.replySent');
        this.changes.markForCheck();
      },
      error: (err: HttpErrorResponse) => {
        this.replying.delete(request.id);
        if (err.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.load();
        } else {
          this.notifications.error('support.replyError');
          this.changes.markForCheck();
        }
      }
    });
  }

  markResolved(request: SupportRequest): void {
    if (this.resolving.has(request.id) || request.status === 'CLOSED') {
      return;
    }
    this.confirm.confirm({
      messageKey: 'support.resolveConfirm',
      confirmKey: 'support.markResolved',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.resolving.has(request.id)) {
        return;
      }
      this.resolving.add(request.id);
      this.changes.markForCheck();
      const req$ = request.version !== undefined
        ? this.support.resolve(request.id, request.version)
        : this.support.resolve(request.id);
      req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: updated => {
          this.resolving.delete(request.id);
          this.requests = this.requests.map(item => item.id === updated.id ? updated : item);
          this.notifications.success('support.resolvedSuccess');
          this.changes.markForCheck();
        },
        error: (err: HttpErrorResponse) => {
          this.resolving.delete(request.id);
          if (err.status === 409) {
            this.notifications.error('errors.recordChangedMeanwhile');
            this.load();
          } else {
            this.notifications.error('support.resolveError');
            this.changes.markForCheck();
          }
        }
      });
    });
  }

  load(): void {
    this.loadSub?.unsubscribe();
    this.loading = true;
    this.loadFailed = false;
    this.changes.markForCheck();
    this.loadSub = this.support.mine().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: requests => {
        this.requests = requests;
        this.loading = false;
        this.loadFailed = false;
        this.changes.markForCheck();
        const fragment = this.route.snapshot?.fragment;
        if (fragment) {
          this.scrollToFragment(fragment);
        }
      },
      error: () => {
        this.loading = false;
        this.loadFailed = true;
        this.notifications.error('support.loadError');
        this.changes.markForCheck();
      }
    });
  }

  /** Empties the form after a send: its submitted state too, or its required fields show an error at once. */
  private resetAfterSubmit(directive: FormGroupDirective | undefined, value?: Parameters<typeof this.form.reset>[0]): void {
    if (directive) {
      directive.resetForm(value);
    } else {
      this.form.reset(value);
    }
  }
}
