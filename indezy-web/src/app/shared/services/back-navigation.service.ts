import { Injectable, inject } from '@angular/core';
import { Location } from '@angular/common';
import { NavigationCancel, NavigationEnd, NavigationError, NavigationStart, Router } from '@angular/router';

interface HistoryEntry {
  id: number;
  url: string;
}

/** Authentication routes that must never stay on the Back stack once the user enters the app. */
const AUTH_ROUTES = /^\/(login|register|forgot-password|reset-password|verify-email)(\/|$)/;

/**
 * Tracks the in-app navigation stack so detail pages' Back buttons return to where the user came from
 * (for example, a company's Contacts tab) instead of a fixed list, falling back when opened directly.
 */
@Injectable({ providedIn: 'root' })
export class BackNavigationService {
  private readonly router = inject(Router);
  private readonly location = inject(Location);

  private readonly stack: HistoryEntry[] = [];
  private cursor = -1;
  private pendingTrigger: NavigationStart['navigationTrigger'] | null = null;
  private pendingRestoredId: number | null = null;
  private pendingReplace = false;
  private started = false;

  /** Begins tracking router navigations; safe to call more than once. */
  start(): void {
    if (this.started) {
      return;
    }
    this.started = true;
    this.router.events.subscribe(event => {
      if (event instanceof NavigationStart) {
        this.pendingTrigger = event.navigationTrigger ?? 'imperative';
        this.pendingRestoredId = event.restoredState?.navigationId ?? null;
        this.pendingReplace = !!this.router.currentNavigation()?.extras.replaceUrl;
      } else if (event instanceof NavigationEnd) {
        this.record(event.id, event.urlAfterRedirects);
        this.resetPending();
      } else if (event instanceof NavigationCancel || event instanceof NavigationError) {
        this.resetPending();
      }
    });
  }

  private resetPending(): void {
    this.pendingTrigger = null;
    this.pendingRestoredId = null;
    this.pendingReplace = false;
  }

  private record(id: number, url: string): void {
    if (AUTH_ROUTES.test(stripQueryAndFragment(url))) {
      this.stack.length = 0;
      this.cursor = -1;
      return;
    }
    if (this.pendingTrigger === 'popstate' && this.pendingRestoredId !== null) {
      const index = this.stack.findIndex(entry => entry.id === this.pendingRestoredId);
      if (index >= 0) {
        this.cursor = index;
        // Keep the browser history entry's navigationId so repeated popstate visits match it again.
        this.stack[index] = { id: this.pendingRestoredId, url };
        return;
      }
    }
    if (this.pendingReplace && this.cursor >= 0) {
      this.stack[this.cursor] = { id, url };
      return;
    }
    this.stack.splice(this.cursor + 1);
    this.stack.push({ id, url });
    this.cursor = this.stack.length - 1;
  }

  /** Clears the session history stack, on sign-out so a previous account's trail is never reused. */
  reset(): void {
    this.stack.length = 0;
    this.cursor = -1;
    this.resetPending();
  }

  /** Whether router navigation tracking has been started. */
  get hasStarted(): boolean {
    return this.started;
  }

  /** Whether there is an earlier page in this session's stack to return to. */
  get canGoBack(): boolean {
    return this.cursor > 0;
  }

  /** The URL directly behind the current page in the session stack, or null when at the start. */
  get previousUrl(): string | null {
    return this.cursor > 0 ? this.stack[this.cursor - 1].url : null;
  }

  /** Returns to the previous in-app page, or navigates to {@code fallback} when opened directly. */
  back(fallback: string | unknown[]): void {
    if (this.canGoBack) {
      this.location.back();
    } else if (typeof fallback === 'string') {
      void this.router.navigateByUrl(fallback);
    } else {
      void this.router.navigate(fallback);
    }
  }

  /**
   * Leaves a create/edit form without stranding it in the Back stack: pops history when the form was opened directly
   * from {@code targetPath}, otherwise replaces the form's history entry with {@code target}.
   */
  leaveForm(target: unknown[], targetPath?: string): void {
    if (targetPath && this.previousUrl && stripQueryAndFragment(this.previousUrl) === stripQueryAndFragment(targetPath) && this.canGoBack) {
      this.location.back();
    } else {
      void this.router.navigate(target, { replaceUrl: true });
    }
  }
}

function stripQueryAndFragment(url: string): string {
  return url.split(/[?#]/, 1)[0];
}
