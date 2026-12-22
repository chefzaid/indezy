import { Injectable } from '@angular/core';

/**
 * The message being written in each conversation, kept while the app is open: switching to another conversation (on
 * the Messages page or in the messenger corner) and back finds it again, and never sends it to the other one.
 */
@Injectable({ providedIn: 'root' })
export class MessageDraftsService {
  private readonly drafts = new Map<number, string>();

  /** Keeps what was written in the conversation; nothing written forgets it. */
  keep(conversationId: number, text: string): void {
    if (text.trim()) {
      this.drafts.set(conversationId, text);
    } else {
      this.drafts.delete(conversationId);
    }
  }

  /** What was being written in the conversation, empty when nothing. */
  of(conversationId: number): string {
    return this.drafts.get(conversationId) ?? '';
  }

  /** Forgets every unsent draft, on sign-out so nothing leaks to another account. */
  clear(): void {
    this.drafts.clear();
  }
}
