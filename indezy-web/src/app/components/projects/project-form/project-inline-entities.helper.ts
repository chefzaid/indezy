import { FormGroup } from '@angular/forms';
import { Subject, takeUntil } from 'rxjs';
import { ClientDto, SourceDto, SourceType, User } from '../../../models';
import { ClientService } from '../../../services/client/client.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { SourceService } from '../../../services/source/source.service';

export interface ProjectInlineEntitiesHost {
  readonly clientService: ClientService;
  readonly sourceService: SourceService;
  readonly notificationService: NotificationService;
  readonly destroy$: Subject<void>;
  readonly projectForm: FormGroup;
  currentUser: User | null;
  clients: ClientDto[];
  intermediaries: ClientDto[];
  sources: SourceDto[];
  addingClientTarget: 'client' | 'middleman' | null;
  inlineClientName: string;
  inlineClientCity: string;
  inlineClientIsFinal: boolean;
  inlineClientSaving: boolean;
  addingSource: boolean;
  inlineSourceName: string;
  inlineSourceType: SourceType;
  inlineSourceLink: string;
  inlineSourceSaving: boolean;
  newClientName?: string;
  newClientIsFinal?: boolean;
  newMiddlemanName?: string;
  newSourceName?: string;
}

/**
 * Coordinates inline client/intermediary and source creation inside {@link ProjectFormComponent}.
 */
export class ProjectInlineEntitiesHelper {
  constructor(private readonly host: ProjectInlineEntitiesHost) {}

  openInlineClient(target: 'client' | 'middleman'): void {
    if (this.host.addingClientTarget === target) {
      this.cancelInlineClient();
      return;
    }
    this.host.addingClientTarget = target;
    this.host.inlineClientName = '';
    this.host.inlineClientCity = '';
    this.host.inlineClientIsFinal = target === 'client';
  }

  cancelInlineClient(): void {
    this.host.addingClientTarget = null;
    this.host.inlineClientName = '';
    this.host.inlineClientCity = '';
    this.host.inlineClientSaving = false;
  }

  saveInlineClient(): void {
    const companyName = this.host.inlineClientName.trim();
    const freelanceId = this.host.currentUser?.id;
    if (!companyName || !freelanceId || this.host.inlineClientSaving) {
      return;
    }
    const target = this.host.addingClientTarget;
    const isFinal = target === 'middleman' ? false : this.host.inlineClientIsFinal;
    this.host.inlineClientSaving = true;
    this.host.clientService.create({
      companyName,
      city: this.host.inlineClientCity.trim() || undefined,
      isFinal,
      freelanceId
    } as ClientDto).pipe(takeUntil(this.host.destroy$)).subscribe({
      next: created => {
        const byName = (a: ClientDto, b: ClientDto): number => a.companyName.localeCompare(b.companyName);
        if (created.isFinal === false) {
          this.host.intermediaries = [...this.host.intermediaries, created].sort(byName);
        } else {
          this.host.clients = [...this.host.clients, created].sort(byName);
        }
        if (target === 'middleman') {
          this.host.newMiddlemanName = undefined;
          this.host.projectForm.patchValue({ middlemanId: created.id });
        } else {
          this.host.newClientName = undefined;
          this.host.newClientIsFinal = undefined;
          this.host.projectForm.patchValue({ clientId: created.id });
        }
        this.host.projectForm.markAsDirty();
        this.host.notificationService.success('projects.form.inlineClientCreated');
        this.cancelInlineClient();
      },
      error: () => {
        this.host.notificationService.error('errors.creatingClient');
        this.host.inlineClientSaving = false;
      }
    });
  }

  toggleInlineSource(): void {
    this.host.addingSource = !this.host.addingSource;
    if (!this.host.addingSource) {
      this.host.inlineSourceName = '';
      this.host.inlineSourceType = 'NETWORK';
      this.host.inlineSourceLink = '';
      this.host.inlineSourceSaving = false;
    }
  }

  saveInlineSource(): void {
    const name = this.host.inlineSourceName.trim();
    const freelanceId = this.host.currentUser?.id;
    if (!name || !freelanceId || this.host.inlineSourceSaving) {
      return;
    }
    this.host.inlineSourceSaving = true;
    this.host.sourceService.create({
      name,
      type: this.host.inlineSourceType,
      link: this.host.inlineSourceLink.trim() || undefined,
      freelanceId
    } as SourceDto).pipe(takeUntil(this.host.destroy$)).subscribe({
      next: created => {
        this.host.sources = [...this.host.sources, created].sort((a, b) => a.name.localeCompare(b.name));
        this.host.newSourceName = undefined;
        this.host.projectForm.patchValue({ sourceId: created.id });
        this.host.projectForm.markAsDirty();
        this.host.notificationService.success('projects.form.inlineSourceCreated');
        this.toggleInlineSource();
      },
      error: () => {
        this.host.notificationService.error('errors.creatingSource');
        this.host.inlineSourceSaving = false;
      }
    });
  }
}
