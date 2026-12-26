import { clearOfflineData, OFFLINE_DATA_GROUP } from './offline-data';

describe('clearOfflineData', () => {
  it('deletes the service worker caches of the workspace answers, and only them', async () => {
    const storage = jasmine.createSpyObj<CacheStorage>('CacheStorage', ['keys', 'delete']);
    storage.keys.and.resolveTo([`ngsw:/:1:data:${OFFLINE_DATA_GROUP}:cache`, `ngsw:/:db:1:data:${OFFLINE_DATA_GROUP}:lru`,
      'ngsw:/:1:assets:app:cache']);
    storage.delete.and.resolveTo(true);

    await clearOfflineData(storage);

    expect(storage.delete.calls.allArgs()).toEqual([[`ngsw:/:1:data:${OFFLINE_DATA_GROUP}:cache`],
      [`ngsw:/:db:1:data:${OFFLINE_DATA_GROUP}:lru`]]);
  });

  it('does nothing without cache storage and supports default global cache storage', async () => {
    await expectAsync(clearOfflineData(null)).toBeResolved();
    await expectAsync(clearOfflineData()).toBeResolved();
    const desc = Object.getOwnPropertyDescriptor(globalThis, 'caches');
    Object.defineProperty(globalThis, 'caches', { value: undefined, configurable: true });
    try {
      await expectAsync(clearOfflineData()).toBeResolved();
    } finally {
      if (desc) {
        Object.defineProperty(globalThis, 'caches', desc);
      }
    }
  });
});
