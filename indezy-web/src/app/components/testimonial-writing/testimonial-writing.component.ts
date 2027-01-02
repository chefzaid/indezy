import { ChangeDetectionStrategy, ChangeDetectorRef, Component, HostListener, OnDestroy, OnInit, inject } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';
import { Subject, takeUntil } from 'rxjs';
import { SIGN_UP_OPEN } from '../../shared/utils/sign-up';

import { PublicTestimonialRequest } from '../../models';
import { NotificationService } from '../../services/notification/notification.service';
import { TestimonialService } from '../../services/testimonial/testimonial.service';
import { PublicPageHeaderComponent } from '../../shared/components/public-page-header/public-page-header.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { LeavesUnsaved, warnIfUnsaved } from '../../shared/guards/unsaved-changes.guard';
import { trimmed } from '../../shared/utils/trimmed-email';

/**
 * The page a client contact opens from a testimonial link, without an account (see docs/features.md#testimonials): who
 * asks, then the testimonial written once, its author agreeing to be named with it. The token comes after the # of the
 * link, so it never reaches a server log.
 */
@Component({
  selector: 'app-testimonial-writing',
  imports: [RouterLink, ReactiveFormsModule, MatButtonModule, MatCardModule, MatCheckboxModule, MatFormFieldModule, MatIconModule, MatInputModule,
    MatProgressSpinnerModule, TranslateModule, PublicPageHeaderComponent, LoadFailedComponent],
  templateUrl: './testimonial-writing.component.html',
  styleUrls: ['./testimonial-writing.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class TestimonialWritingComponent implements OnInit, OnDestroy, LeavesUnsaved {
  private readonly route = inject(ActivatedRoute);
  private readonly testimonials = inject(TestimonialService);
  private readonly notifications = inject(NotificationService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroy$ = new Subject<void>();

  readonly form = inject(FormBuilder).nonNullable.group({
    authorName: ['', [trimmed(Validators.required), Validators.maxLength(120)]],
    authorTitle: ['', Validators.maxLength(160)],
    text: ['', [trimmed(Validators.required), trimmed(Validators.minLength(20)), Validators.maxLength(1500)]],
    consent: [false, Validators.requiredTrue]
  });

  hasUnsavedChanges(): boolean {
    return !!this.request && !this.request.answered && !this.isSending && this.form.dirty;
  }

  @HostListener('window:beforeunload', ['$event'])
  warnBeforeUnload(event: BeforeUnloadEvent): void {
    warnIfUnsaved(this, event);
  }

  /** Once written, its author may create an account, without having to. */
  readonly signUpOpen = SIGN_UP_OPEN;
  request?: PublicTestimonialRequest;
  isLoading = true;
  invalidLink = false;
  /** The link could not be read (offline, a server error), not that it leads nowhere: worth trying again. */
  loadFailed = false;
  isSending = false;
  private token = '';

  ngOnInit(): void {
    const applyFragment = (fragment: string | null): void => {
      const next = (fragment ?? '').trim();
      if (next === this.token && (this.request || this.invalidLink)) {
        return;
      }
      this.token = next;
      this.request = undefined;
      this.invalidLink = false;
      this.loadFailed = false;
      this.form.reset({ authorName: '', authorTitle: '', text: '', consent: false });
      if (!this.token) {
        this.isLoading = false;
        this.invalidLink = true;
        this.changes.markForCheck();
        return;
      }
      this.load();
    };
    if (this.route.fragment) {
      this.route.fragment.pipe(takeUntil(this.destroy$)).subscribe(applyFragment);
    } else {
      applyFragment(this.route.snapshot.fragment);
    }
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  private loadSub?: import('rxjs').Subscription;

  load(): void {
    this.loadSub?.unsubscribe();
    this.isLoading = true;
    this.loadFailed = false;
    this.loadSub = this.testimonials.open(this.token).pipe(takeUntil(this.destroy$)).subscribe({
      next: request => {
        this.request = request;
        this.form.patchValue({ authorName: request.recipientName ?? '', authorTitle: request.authorTitle ?? '' });
        this.isLoading = false;
        this.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.isLoading = false;
        this.invalidLink = error.status === 404;
        this.loadFailed = !this.invalidLink;
        this.changes.markForCheck();
      }
    });
  }

  send(): void {
    if (this.form.invalid || this.isSending) {
      this.form.markAllAsTouched();
      return;
    }
    this.isSending = true;
    const { authorName, authorTitle, text, consent } = this.form.getRawValue();
    this.testimonials.answer(this.token, { authorName: authorName.trim(), authorTitle: authorTitle.trim() || null, text: text.trim(), consent })
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: request => {
          this.request = request;
          this.isSending = false;
          this.changes.markForCheck();
        },
        error: (error: HttpErrorResponse) => {
          this.isSending = false;
          this.notifications.error(error.status === 409 ? 'testimonialWriting.alreadyWritten' : 'testimonialWriting.sendError', 5000);
          this.changes.markForCheck();
        }
      });
  }
}
