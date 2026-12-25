import { TestBed } from '@angular/core/testing';

import { AuthService } from '../auth/auth.service';
import { NetworkEvent, NetworkStreamService } from './network-stream.service';

describe('NetworkStreamService', () => {
  let token: string | null;
  let service: NetworkStreamService;

  /** A response whose body sends the chunks, then ends. */
  function streamed(chunks: string[], status = 200): Response {
    const encoder = new TextEncoder();
    const body = new ReadableStream<Uint8Array>({
      start(controller) {
        chunks.forEach(chunk => controller.enqueue(encoder.encode(chunk)));
        controller.close();
      }
    });
    return new Response(status === 200 ? body : null, { status, headers: { 'Content-Type': 'text/event-stream' } });
  }

  const settle = (ms = 20): Promise<void> => new Promise(resolve => setTimeout(resolve, ms));

  beforeEach(() => {
    token = 'jwt';
    TestBed.configureTestingModule({ providers: [{ provide: AuthService, useValue: { getToken: () => token } }] });
    service = TestBed.inject(NetworkStreamService);
  });

  afterEach(() => service.stop());

  it('reads the events with the token, says it is open, and opens again when the stream ends', async () => {
    const fetches = spyOn(window, 'fetch').and.returnValues(
      Promise.resolve(streamed(['event:ready\ndata:{}\n\n', ':ping\n\nevent:mess', 'age\r\ndata:{"type":"message","conversationId":4}\n\n',
        'event:typing\ndata:{"conversationId":4,"name":"Léo"}\n\nevent:notice\ndata:not json\n\nevent:read\n\n'])),
      new Promise<Response>(() => undefined));
    const events: NetworkEvent[] = [];
    const open: boolean[] = [];
    service.events.subscribe(event => events.push(event));
    service.open.subscribe(state => open.push(state));
    service.start();
    service.start();
    await settle();
    const [url, init] = fetches.calls.first().args as [string, RequestInit];
    expect(url).toMatch(/\/network\/stream$/);
    expect((init.headers as Record<string, string>)['Authorization']).toBe('Bearer jwt');
    expect(events).toEqual([{ type: 'message', conversationId: 4 }, { type: 'typing', conversationId: 4, name: 'Léo' }]);
    expect(open).toEqual([false, true, false]);
    // Ended at once: opened again after a pause, not in a loop.
    expect(fetches).toHaveBeenCalledTimes(1);
    await settle(2_100);
    expect(fetches).toHaveBeenCalledTimes(2);
    expect(service.connected).toBeFalse();
  });

  it('reads the fields with the space Spring writes after their colon', async () => {
    spyOn(window, 'fetch').and.returnValues(
      Promise.resolve(streamed(['event: ready\ndata: {}\n\n', 'event: message\ndata: {"type":"message","conversationId":7}\n\n'])),
      new Promise<Response>(() => undefined));
    const events: NetworkEvent[] = [];
    service.events.subscribe(event => events.push(event));
    service.start();
    await settle();
    expect(events).toEqual([{ type: 'message', conversationId: 7 }]);
  });

  it('waits longer after each failure, and opens no more once refused or signed out', async () => {
    jasmine.clock().install();
    try {
      const fetches = spyOn(window, 'fetch').and.returnValues(Promise.reject(new Error('offline')), Promise.resolve(streamed([], 500)),
        Promise.resolve(streamed([], 404)));
      service.start();
      await Promise.resolve();
      await Promise.resolve();
      jasmine.clock().tick(2_000);
      for (let i = 0; i < 5; i++) {
        await Promise.resolve();
      }
      expect(fetches).toHaveBeenCalledTimes(2);
      jasmine.clock().tick(3_999);
      expect(fetches).toHaveBeenCalledTimes(2);
      jasmine.clock().tick(1);
      for (let i = 0; i < 5; i++) {
        await Promise.resolve();
      }
      expect(fetches).toHaveBeenCalledTimes(3);
      jasmine.clock().tick(120_000);
      expect(fetches).toHaveBeenCalledTimes(3);
    } finally {
      jasmine.clock().uninstall();
    }
    token = null;
    service.stop();
    service.start();
    expect(service.connected).toBeFalse();
  });

  it('opens again at once after a stream that lasted', async () => {
    const fetches = spyOn(window, 'fetch').and.returnValues(Promise.resolve(streamed(['event:ready\ndata:{}\n\n'])),
      new Promise<Response>(() => undefined));
    // Opened, then ended 15 minutes later.
    spyOn(Date, 'now').and.returnValues(0, 15 * 60 * 1000);
    service.start();
    await settle();
    expect(fetches).toHaveBeenCalledTimes(2);
  });

  it('marks disconnected on 401/409 refusal and retries once if token refreshed on 401', async () => {
    const fetches = spyOn(window, 'fetch').and.returnValues(
      Promise.resolve(streamed(['event:ready\ndata:{}\n\n'])),
      Promise.resolve(streamed([], 401)),
      Promise.resolve(streamed([], 409)));
    spyOn(Date, 'now').and.returnValues(0, 15 * 60 * 1000);
    service.start();
    await settle();
    expect(service.connected).toBeFalse();
    expect(fetches).toHaveBeenCalledTimes(2);

    // Non-network member (409) stops without retrying and stays disconnected.
    service.stop();
    service.start();
    await settle();
    expect(service.connected).toBeFalse();
    expect(fetches).toHaveBeenCalledTimes(3);
  });

  it('reconnects immediately on 401 when token refreshed, resumes on online event, and cleans up on destroy', async () => {
    jasmine.clock().install();
    try {
      let attempt = 0;
      const fetches = spyOn(window, 'fetch').and.callFake(() => {
        attempt++;
        if (attempt === 1) {
          token = 'jwt-refreshed';
          return Promise.resolve(streamed([], 401));
        }
        if (attempt === 2) {
          return Promise.reject(new Error('network blip'));
        }
        return new Promise<Response>(() => undefined);
      });

      service.start();
      for (let i = 0; i < 6; i++) {
        await Promise.resolve();
      }
      // Attempt 1 got 401 with refreshed token -> immediately ran attempt 2 (which failed and scheduled retry)
      expect(fetches).toHaveBeenCalledTimes(2);
      const secondHeaders = (fetches.calls.argsFor(1)[1] as RequestInit).headers as Record<string, string>;
      expect(secondHeaders['Authorization']).toBe('Bearer jwt-refreshed');

      // Firing 'online' while retry timer is pending immediately reconnects (attempt 3)
      window.dispatchEvent(new Event('online'));
      for (let i = 0; i < 4; i++) {
        await Promise.resolve();
      }
      expect(fetches).toHaveBeenCalledTimes(3);

      // ngOnDestroy aborts the active stream cleanly
      service.ngOnDestroy();
      expect(service.connected).toBeFalse();
    } finally {
      jasmine.clock().uninstall();
    }
  });

  it('no-ops when fetch is unavailable and ignores late rejection from a superseded controller', async () => {
    const originalFetch = globalThis.fetch;
    Object.defineProperty(globalThis, 'fetch', { value: undefined, configurable: true, writable: true });
    try {
      service.start();
      expect(service.connected).toBeFalse();
    } finally {
      Object.defineProperty(globalThis, 'fetch', { value: originalFetch, configurable: true, writable: true });
    }

    let rejectFirst!: (err: Error) => void;
    spyOn(window, 'fetch').and.returnValue(new Promise<Response>((_res, rej) => { rejectFirst = rej; }));
    service.start();
    service.stop();
    rejectFirst(new Error('late abort'));
    await settle();
    expect(service.connected).toBeFalse();
  });
});
