import { ChangeDetectorRef, DestroyRef } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { FormControl } from '@angular/forms';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { catchError, of } from 'rxjs';
import { Conversation, Message, Offer, ProjectDto } from '../../../models';
import { AuthService } from '../../../services/auth/auth.service';
import { NetworkMessagesService } from '../../../services/network/network-messages.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { OfferService } from '../../../services/offer/offer.service';
import { defaultOfferQuery } from '../../../services/offer/offer-query';
import { ProjectService } from '../../../services/project/project.service';
import { ConfidentialityGuardService } from '../confidentiality/confidentiality-guard.service';

const OPPORTUNITIES_SHOWN = 20;

export interface MessageShareHost {
  readonly api: NetworkMessagesService;
  readonly notifications: NotificationService;
  readonly changes: ChangeDetectorRef;
  readonly destroyRef: DestroyRef;
  readonly projects: ProjectService;
  readonly offerService: OfferService | null;
  readonly auth: AuthService;
  readonly confidentiality: ConfidentialityGuardService;
  readonly draft: FormControl<string>;
  readonly takingIds: Set<number>;
  conversationId: number;
  conversation: Conversation | null;
  messages: Message[];
  opportunities: ProjectDto[] | null;
  feedOffers: Offer[] | null;
  sending: boolean;
  replyTo: Message | null;
  recordSentMessage(message: Message): void;
}

/**
 * Coordinates opportunity/offer sharing and pipeline take actions extracted from {@link MessageThreadComponent}.
 */
export class MessageShareHelper {
  private loadingOpportunities = false;
  private loadingFeedOffers = false;

  constructor(private readonly host: MessageShareHost) {}

  loadOpportunities(): void {
    if (this.host.opportunities === null && !this.loadingOpportunities) {
      this.loadingOpportunities = true;
      const user = this.host.auth.getUser();
      this.host.projects.getByFreelanceId(user?.id ?? 0).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
        next: found => {
          this.loadingOpportunities = false;
          this.host.opportunities = [...found].filter(project => !project.archivedAt).reverse().slice(0, OPPORTUNITIES_SHOWN);
          this.host.changes.markForCheck();
        },
        error: () => {
          this.loadingOpportunities = false;
          this.host.opportunities = [];
          this.host.notifications.error('network.messages.loadError');
          this.host.changes.markForCheck();
        }
      });
    }
    if (this.host.feedOffers === null && this.host.offerService && !this.loadingFeedOffers) {
      this.loadingFeedOffers = true;
      this.host.offerService.search({ ...defaultOfferQuery(), page: 0, size: 10 })
        .pipe(catchError(() => of(null)), takeUntilDestroyed(this.host.destroyRef))
        .subscribe(found => {
          this.loadingFeedOffers = false;
          this.host.feedOffers = found?.content ?? [];
          this.host.changes.markForCheck();
        });
    }
  }

  shareOffer(offer: Offer): void {
    if (this.host.sending || !this.host.conversation || this.host.conversation.closed) {
      return;
    }
    const targetId = this.host.conversationId;
    const text = this.host.draft.value.trim();
    if (!text) {
      this.sendSharedOffer(targetId, offer, '');
      return;
    }
    this.host.sending = true;
    this.host.confidentiality.review(text).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe(choice => {
      if (targetId !== this.host.conversationId) {
        this.host.sending = false;
        return;
      }
      if (choice?.action === 'publish') {
        this.sendSharedOffer(targetId, offer, choice.text);
        return;
      }
      this.host.sending = false;
      if (choice) {
        this.host.draft.setValue(choice.text);
        this.host.notifications.success('network.confidentiality.anonymized');
      }
      this.host.changes.markForCheck();
    });
  }

  share(project: ProjectDto): void {
    if (this.host.sending || !this.host.conversation || this.host.conversation.closed) {
      return;
    }
    const targetId = this.host.conversationId;
    const text = this.host.draft.value.trim();
    if (!text) {
      this.sendSharedOpportunity(targetId, project, '');
      return;
    }
    this.host.sending = true;
    this.host.confidentiality.review(text).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe(choice => {
      if (targetId !== this.host.conversationId) {
        this.host.sending = false;
        return;
      }
      if (choice?.action === 'publish') {
        this.sendSharedOpportunity(targetId, project, choice.text);
        return;
      }
      this.host.sending = false;
      if (choice) {
        this.host.draft.setValue(choice.text);
        this.host.notifications.success('network.confidentiality.anonymized');
      }
      this.host.changes.markForCheck();
    });
  }

  take(message: Message): void {
    if (this.host.takingIds.has(message.id)) {
      return;
    }
    this.host.takingIds.add(message.id);
    this.host.api.take(message.id).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: project => {
        this.host.takingIds.delete(message.id);
        this.host.messages = this.host.messages.map(item => item.id === message.id && item.card
          ? { ...item, card: { ...item.card, takenProjectId: project.id ?? null } }
          : item);
        this.host.notifications.success('network.pipeline.added');
        this.host.changes.markForCheck();
      },
      error: (error: HttpErrorResponse) => {
        this.host.takingIds.delete(message.id);
        this.host.notifications.error(error.status === 409 ? 'network.messages.cardAlready' : 'network.messages.cardError');
        this.host.changes.markForCheck();
      }
    });
  }

  private sendSharedOffer(id: number, offer: Offer, text: string): void {
    this.host.sending = true;
    this.host.api.send(id, text, this.host.replyTo?.id ?? null, null, [], offer.id)
      .pipe(takeUntilDestroyed(this.host.destroyRef))
      .subscribe({
        next: message => {
          this.host.sending = false;
          if (id !== this.host.conversationId) {
            return;
          }
          this.host.recordSentMessage(message);
        },
        error: () => {
          this.host.sending = false;
          this.host.notifications.error('network.messages.sendError');
        }
      });
  }

  private sendSharedOpportunity(id: number, project: ProjectDto, text: string): void {
    this.host.sending = true;
    this.host.api.send(id, text, this.host.replyTo?.id ?? null, project.id ?? null)
      .pipe(takeUntilDestroyed(this.host.destroyRef))
      .subscribe({
        next: message => {
          this.host.sending = false;
          if (id !== this.host.conversationId) {
            return;
          }
          this.host.recordSentMessage(message);
        },
        error: () => {
          this.host.sending = false;
          this.host.notifications.error('network.messages.sendError');
        }
      });
  }
}
