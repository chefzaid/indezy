import { Injectable } from '@angular/core';
import { Observable, shareReplay, tap } from 'rxjs';

/** Reads shared while they are this recent: the parts of one page asking at once make one request. */
const SHARED_FOR_MS = 5000;

/**
 * Reads several parts of a page make at once (the profile's tabs, the network's columns) share one request, for a few
 * seconds and for the session that read them. Any write forgets them all ({@link sharedReadsInterceptor}): a change made
 * anywhere (the profile changes the network card) is read again. A failure is not kept.
 */
@Injectable({ providedIn: 'root' })
export class SharedReads {
  private readonly reads = new Map<string, { at: number; read: Observable<unknown> }>();

  share<T>(kind: string, read: () => Observable<T>): Observable<T> {
    // Kept for the session that read it: signed in as someone else, nothing of the account before is shared.
    const key = `${kind}:${globalThis.localStorage?.getItem('indezy_token') ?? ''}`;
    const known = this.reads.get(key);
    if (known && Date.now() - known.at < SHARED_FOR_MS) {
      return known.read as Observable<T>;
    }
    const fresh = read().pipe(tap({ error: () => this.reads.delete(key) }), shareReplay({ bufferSize: 1, refCount: false }));
    this.reads.set(key, { at: Date.now(), read: fresh });
    return fresh;
  }

  /** Something was written: every read asks the server again. */
  forget(): void {
    this.reads.clear();
  }
}
