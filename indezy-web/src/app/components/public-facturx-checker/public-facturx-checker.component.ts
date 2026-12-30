import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { ActivatedRoute, RouterModule } from '@angular/router';
import { MatCardModule } from '@angular/material/card';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { environment } from '../../../environments/environment';
import { PublicPageHeaderComponent } from '../../shared/components/public-page-header/public-page-header.component';

export interface FacturXCheckItem {
  code: string;
  status: 'PASS' | 'WARN' | 'FAIL';
  detail: string;
}

export interface FacturXExtractedSummary {
  invoiceNumber: string | null;
  issueDate: string | null;
  dueDate: string | null;
  currency: string | null;
  sellerName: string | null;
  sellerId: string | null;
  buyerName: string | null;
  totalHt: string | null;
  totalVat: string | null;
  totalTtc: string | null;
}

export interface FacturXCheckReport {
  overallStatus: 'PASS' | 'WARN' | 'FAIL';
  pdfA3: boolean;
  hasFacturXml: boolean;
  detectedProfile: string | null;
  pageCount: number;
  extracted: FacturXExtractedSummary | null;
  checks: FacturXCheckItem[];
}

@Component({
  selector: 'app-public-facturx-checker',
  standalone: true,
  imports: [
    CommonModule, RouterModule, MatCardModule, MatButtonModule, MatIconModule,
    MatProgressSpinnerModule, TranslateModule, PublicPageHeaderComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-public-page-header></app-public-page-header>
    <div class="checker-page" data-public-facturx-checker>
      <header class="hero">
        <h1>{{ 'publicCalc.facturx.title' | translate }}</h1>
        <p class="lead">{{ 'publicCalc.facturx.subtitle' | translate }}</p>
      </header>

      <mat-card class="upload-card">
        <mat-card-content>
          <div class="drop-zone" (dragover)="onDragOver($event)" (drop)="onDrop($event)">
            <mat-icon class="big-icon">upload_file</mat-icon>
            <p>{{ 'publicCalc.facturx.dropHint' | translate }}</p>
            <input #fileInput type="file" accept="application/pdf,.pdf" (change)="onFileSelected($event)" hidden>
            <button mat-flat-button color="primary" type="button" (click)="fileInput.click()" [disabled]="checking()" data-pick-facturx-pdf>
              {{ 'publicCalc.facturx.choosePdf' | translate }}
            </button>
            <p class="privacy-note">
              <mat-icon>verified_user</mat-icon>
              {{ 'publicCalc.facturx.privacyNote' | translate }}
            </p>
          </div>
          @if (errorMsg()) {
            <p class="error-text" role="alert">{{ errorMsg() }}</p>
          }
        </mat-card-content>
      </mat-card>

      @if (checking()) {
        <div class="center-state"><mat-spinner diameter="32" [attr.aria-label]="'common.loading' | translate"></mat-spinner></div>
      } @else if (report(); as r) {
        <mat-card class="report-card" data-facturx-report>
          <mat-card-header>
            <mat-card-title>
              {{ 'publicCalc.facturx.resultTitle' | translate }} —
              <span class="badge" [class]="'badge-' + r.overallStatus.toLowerCase()">{{ r.overallStatus }}</span>
            </mat-card-title>
            <mat-card-subtitle>
              @if (r.detectedProfile) {
                {{ 'publicCalc.facturx.profile' | translate:{ profile: r.detectedProfile, pages: r.pageCount } }}
              } @else {
                {{ 'publicCalc.facturx.noProfile' | translate:{ pages: r.pageCount } }}
              }
            </mat-card-subtitle>
          </mat-card-header>
          <mat-card-content>
            <ul class="check-list">
              @for (item of r.checks; track item.code) {
                <li>
                  <mat-icon aria-hidden="true" [class]="'icon-' + item.status.toLowerCase()">
                    {{ item.status === 'PASS' ? 'check_circle' : item.status === 'WARN' ? 'warning' : 'error' }}
                  </mat-icon>
                  <div>
                    <strong>{{ 'publicCalc.facturx.checks.' + item.code | translate }}</strong>
                    <p class="detail">{{ item.detail }}</p>
                  </div>
                </li>
              }
            </ul>

            @if (r.extracted; as ex) {
              <div class="extracted-grid">
                @if (ex.invoiceNumber) { <div><span>{{ 'publicCalc.facturx.fields.number' | translate }}</span><strong>{{ ex.invoiceNumber }}</strong></div> }
                @if (ex.sellerName) { <div><span>{{ 'publicCalc.facturx.fields.seller' | translate }}</span><strong>{{ ex.sellerName }}</strong></div> }
                @if (ex.buyerName) { <div><span>{{ 'publicCalc.facturx.fields.buyer' | translate }}</span><strong>{{ ex.buyerName }}</strong></div> }
                @if (ex.totalHt) { <div><span>{{ 'publicCalc.facturx.fields.ht' | translate }}</span><strong>{{ ex.totalHt }} {{ ex.currency }}</strong></div> }
                @if (ex.totalVat) { <div><span>{{ 'publicCalc.facturx.fields.vat' | translate }}</span><strong>{{ ex.totalVat }} {{ ex.currency }}</strong></div> }
                @if (ex.totalTtc) { <div><span>{{ 'publicCalc.facturx.fields.ttc' | translate }}</span><strong>{{ ex.totalTtc }} {{ ex.currency }}</strong></div> }
              </div>
            }
          </mat-card-content>
        </mat-card>
      }

      <mat-card class="cta-card">
        <mat-card-content class="cta-row">
          <div>
            <h2>{{ 'publicCalc.facturx.ctaTitle' | translate }}</h2>
            <p>{{ 'publicCalc.facturx.ctaText' | translate }}</p>
          </div>
          <a mat-flat-button color="primary" routerLink="/register">{{ 'publicCalc.facturx.ctaButton' | translate }}</a>
        </mat-card-content>
      </mat-card>
    </div>
  `,
  styles: [`
    .checker-page { max-width: 920px; margin: 0 auto; padding: 24px 16px 48px; display: flex; flex-direction: column; gap: 20px; }
    .hero h1 { margin: 0 0 8px; font-size: 1.9rem; }
    .lead { margin: 0; opacity: 0.8; }
    .drop-zone { border: 2px dashed var(--app-border); border-radius: 12px; padding: 32px 16px; text-align: center; display: flex; flex-direction: column; align-items: center; gap: 10px; }
    .big-icon { font-size: 40px; width: 40px; height: 40px; opacity: 0.7; }
    .privacy-note { display: inline-flex; align-items: center; gap: 6px; font-size: 0.85rem; opacity: 0.8; margin: 8px 0 0; }
    .error-text { color: var(--app-danger-text, #b91c1c); margin-top: 12px; }
    .center-state { display: flex; justify-content: center; padding: 32px; }
    .check-list { list-style: none; padding: 0; margin: 0; display: flex; flex-direction: column; gap: 10px; }
    .check-list li { display: flex; align-items: flex-start; gap: 10px; padding: 8px 0; border-bottom: 1px solid var(--app-border); }
    .detail { margin: 2px 0 0; opacity: 0.8; font-size: 0.9rem; }
    .icon-pass { color: var(--app-success-text, #047857); }
    .icon-warn { color: var(--app-warning-text, #b45309); }
    .icon-fail { color: var(--app-danger-text, #b91c1c); }
    :host-context(.dark-theme) .error-text, :host-context(.dark-theme) .icon-fail { color: #fca5a5; }
    :host-context(.dark-theme) .icon-pass { color: #6ee7b7; }
    :host-context(.dark-theme) .icon-warn { color: #fcd34d; }
    .badge { padding: 2px 8px; border-radius: 10px; font-size: 0.85rem; }
    .badge-pass { background: #d1fae5; color: #065f46; }
    .badge-warn { background: #fef3c7; color: #92400e; }
    .badge-fail { background: #fee2e2; color: #991b1b; }
    .extracted-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(180px, 1fr)); gap: 12px; margin-top: 16px; padding-top: 12px; border-top: 1px solid var(--app-border); }
    .extracted-grid div { display: flex; flex-direction: column; gap: 2px; }
    .extracted-grid span { font-size: 0.8rem; opacity: 0.75; }
    .cta-row { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 16px; }
    .cta-row h2 { margin: 0 0 4px; font-size: 1.2rem; }
    .cta-row p { margin: 0; opacity: 0.8; }
  `]
})
export class PublicFacturXCheckerComponent implements OnInit {
  private readonly http = inject(HttpClient);
  private readonly route = inject(ActivatedRoute);
  private readonly translate = inject(TranslateService);
  private readonly destroyRef = inject(DestroyRef);

  readonly checking = signal(false);
  readonly report = signal<FacturXCheckReport | null>(null);
  readonly errorMsg = signal<string | null>(null);

  ngOnInit(): void {
    const lang = this.route.snapshot.data['language'];
    if (lang === 'en' || lang === 'fr') {
      this.translate.use(lang);
    }
  }

  onDragOver(event: DragEvent): void {
    event.preventDefault();
  }

  onDrop(event: DragEvent): void {
    event.preventDefault();
    const file = event.dataTransfer?.files?.[0];
    if (file) { this.submitFile(file); }
  }

  onFileSelected(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (file) { this.submitFile(file); }
  }

  submitFile(file: File): void {
    if (this.checking()) {
      return;
    }
    this.errorMsg.set(null);
    this.report.set(null);
    const isPdf = file.type === 'application/pdf' || file.name.toLowerCase().endsWith('.pdf');
    if (!isPdf) {
      this.errorMsg.set(this.translate.instant('publicCalc.facturx.checkError'));
      return;
    }
    if (file.size > 5 * 1024 * 1024) {
      this.errorMsg.set(this.translate.instant('publicCalc.facturx.tooLarge'));
      return;
    }
    const form = new FormData();
    form.append('file', file, file.name);
    this.checking.set(true);
    this.http.post<FacturXCheckReport>(`${environment.apiUrl}/public/tools/facturx-check`, form)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
      next: (res) => {
        this.report.set(res);
        this.checking.set(false);
      },
      error: (err) => {
        this.errorMsg.set(err?.error?.message || this.translate.instant('publicCalc.facturx.checkError'));
        this.checking.set(false);
      }
    });
  }
}
