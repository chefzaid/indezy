import { ChangeDetectionStrategy, Component, OnDestroy, OnInit, inject } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { CommonModule } from '@angular/common';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatChipsModule } from '@angular/material/chips';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { Title } from '@angular/platform-browser';
import { TranslateModule } from '@ngx-translate/core';
import { Subject, of, takeUntil } from 'rxjs';

import { Education, PublicProfile } from '../../models';
import { environment } from '../../../environments/environment';
import { PublicProfileService } from '../../services/public-profile/public-profile.service';
import { PublicPageHeaderComponent } from '../../shared/components/public-page-header/public-page-header.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { countKey } from '../../shared/utils/count-key';
import { externalUrl } from '../../shared/utils/external-url';

/** A freelancer's public profile, opened from its link without an account. */
@Component({
  selector: 'app-public-profile',
  imports: [CommonModule, RouterLink, MatButtonModule, MatCardModule, MatChipsModule, MatIconModule, MatProgressSpinnerModule, TranslateModule,
    PublicPageHeaderComponent, LoadFailedComponent],
  templateUrl: './public-profile.component.html',
  styleUrls: ['./public-profile.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class PublicProfileComponent implements OnInit, OnDestroy {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;
  readonly externalUrl = externalUrl;

  private readonly route = inject(ActivatedRoute);
  private readonly profiles = inject(PublicProfileService);
  private readonly title = inject(Title);
  private readonly destroy$ = new Subject<void>();

  profile?: PublicProfile;
  isLoading = true;

  /** "2010 – 2015", or the one year known. */
  years(education: Education): string {
    return [education.startYear, education.endYear].filter(year => !!year).join(' – ');
  }
  /** No profile at this address: unknown, or hidden by the freelancer. */
  notFound = false;
  /** The profile could not be read (offline, a server error): worth trying again. */
  failed = false;

  private currentSlug = '';

  ngOnInit(): void {
    (this.route.paramMap ?? of(this.route.snapshot.paramMap)).pipe(takeUntil(this.destroy$)).subscribe(params => {
      this.currentSlug = params.get('slug') ?? '';
      this.load();
    });
  }

  load(): void {
    const slug = this.currentSlug || this.route.snapshot.paramMap.get('slug') || '';
    this.isLoading = true;
    this.notFound = false;
    this.failed = false;
    this.profile = undefined;
    this.profiles.view(slug).pipe(takeUntil(this.destroy$)).subscribe({
      next: profile => {
        this.profile = profile;
        this.isLoading = false;
        this.title.setTitle(`${this.fullName} – Indezy`);
      },
      error: (error: HttpErrorResponse) => {
        this.notFound = error.status === 404;
        this.failed = !this.notFound;
        this.isLoading = false;
      }
    });
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  get fullName(): string {
    return `${this.profile?.firstName ?? ''} ${this.profile?.lastName ?? ''}`.trim();
  }

  get initials(): string {
    return `${this.profile?.firstName?.[0] ?? ''}${this.profile?.lastName?.[0] ?? ''}`.toUpperCase();
  }

  get publicCvUrl(): string {
    const slug = this.currentSlug || this.route.snapshot.paramMap.get('slug') || '';
    return `${environment.apiUrl}/public/profiles/${encodeURIComponent(slug)}/cv.pdf`;
  }
}
