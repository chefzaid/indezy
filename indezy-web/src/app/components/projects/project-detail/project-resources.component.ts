import { ChangeDetectionStrategy, Component, Input } from '@angular/core';
import { ProjectAttachmentsComponent } from '../project-attachments/project-attachments.component';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { MatDividerModule } from '@angular/material/divider';
import { TranslateModule } from '@ngx-translate/core';
import { externalUrl } from '../../../shared/utils/external-url';

@Component({
  selector: 'app-project-resources',
  imports: [MatCardModule, MatIconModule, MatDividerModule, TranslateModule, ProjectAttachmentsComponent],
  // Checked with the page, so the files it holds show what they load.
  changeDetection: ChangeDetectionStrategy.Eager,
  template: `
    <mat-card>
      <mat-card-header>
        <mat-card-title><mat-icon>folder</mat-icon>{{ 'projects.detail.documentsAndLinks' | translate }}</mat-card-title>
      </mat-card-header>
      <mat-card-content>
        <app-project-attachments [projectId]="projectId"></app-project-attachments>
        @if (documents.length || link) { <mat-divider></mat-divider> }
        @for (document of documents; track document) {
          <div class="document"><mat-icon>description</mat-icon><span>{{ document }}</span></div>
        }
        @if (documents.length && link) { <mat-divider></mat-divider> }
        @if (link) {
          <div class="link-row">
            <span class="label"><mat-icon>link</mat-icon>{{ 'projects.detail.projectLink' | translate }}</span>
            @if (safeLink; as href) {
              <a [href]="href" target="_blank" rel="noopener noreferrer">
                <span class="link-text">{{ link }}</span><mat-icon>open_in_new</mat-icon>
              </a>
            } @else {
              <span class="link-text">{{ link }}</span>
            }
          </div>
        }
      </mat-card-content>
    </mat-card>
  `,
  styles: `
    :host { min-width: 0; }
    mat-card-title { display: flex; align-items: center; gap: 8px; font-size: 1.1rem; }
    mat-card-title mat-icon { font-size: 1.2rem; width: 1.2rem; height: 1.2rem; color: var(--app-link); }
    mat-card-content { padding-top: 16px; }
    .document, .label, a { display: flex; align-items: center; gap: 8px; }
    .document { padding: 8px 0; overflow-wrap: anywhere; }
    .document mat-icon, .label mat-icon { flex-shrink: 0; font-size: 1rem; width: 1rem; height: 1rem; }
    .document mat-icon, .label { color: var(--app-text-muted); }
    .label { flex: 0 0 auto; font-weight: 500; }
    .link-row { display: flex; justify-content: space-between; align-items: flex-start; gap: 12px; padding: 12px 0; }
    a { flex: 1 1 0; justify-content: flex-end; color: var(--app-link); text-decoration: none; min-width: 0; max-width: 100%; }
    .link-text { min-width: 0; overflow-wrap: anywhere; text-align: right; }
    a:hover { text-decoration: underline; }
    a mat-icon { flex-shrink: 0; font-size: .9rem; width: .9rem; height: .9rem; }
    @media (max-width: 599.98px) { .link-row { flex-direction: column; } a { width: 100%; justify-content: flex-start; } .link-text { text-align: left; } }
  `
})
export class ProjectResourcesComponent {
  @Input({ required: true }) projectId!: number;
  @Input() documents: string[] = [];
  @Input() link?: string;

  get safeLink(): string | null {
    return externalUrl(this.link);
  }
}
