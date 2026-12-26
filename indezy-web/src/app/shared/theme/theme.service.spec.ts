import { TestBed } from '@angular/core/testing';
import { ThemeService } from './theme.service';

describe('ThemeService', () => {
  let service: ThemeService;

  beforeEach(() => {
    localStorage.removeItem('indezy-theme');
    service = TestBed.inject(ThemeService);
  });

  afterEach(() => {
    document.documentElement.classList.remove('dark-theme');
    localStorage.removeItem('indezy-theme');
  });

  it('switches the document to the dark theme and remembers it', () => {
    service.apply('dark');
    expect(document.documentElement.classList).toContain('dark-theme');
    expect(service.isDark()).toBeTrue();
    expect(localStorage.getItem('indezy-theme')).toBe('dark');
  });

  it('falls back to light for unknown values', () => {
    service.apply('dark');
    service.apply('sepia');
    expect(localStorage.getItem('indezy-theme')).toBe('light');
    expect(document.documentElement.classList).not.toContain('dark-theme');
  });

  it('restores the saved preference', () => {
    localStorage.setItem('indezy-theme', 'dark');
    service.restore();
    expect(service.isDark()).toBeTrue();
  });

  it('follows the system preference without writing localStorage when no choice was saved', () => {
    localStorage.removeItem('indezy-theme');
    const setItem = spyOn(localStorage, 'setItem');
    service.restore();
    expect(setItem).not.toHaveBeenCalled();
    expect(localStorage.getItem('indezy-theme')).toBeNull();
  });

  it('updates theme-color meta tag, handles auto mode, storage errors, and ngOnDestroy', () => {
    const meta = document.createElement('meta');
    meta.name = 'theme-color';
    document.head.appendChild(meta);
    try {
      service.apply('dark');
      expect(meta.getAttribute('content')).toBe('#13121b');
      service.apply('light');
      expect(meta.getAttribute('content')).toBe('#f5f2ff');
      service.apply('auto');
      expect(localStorage.getItem('indezy-theme')).toBe('auto');

      spyOn(localStorage, 'getItem').and.throwError('SecurityError');
      spyOn(localStorage, 'setItem').and.throwError('QuotaExceededError');
      expect(() => service.restore()).not.toThrow();
      expect(() => service.apply('dark')).not.toThrow();
      expect(service.isDark()).toBeTrue();
      expect(() => service.ngOnDestroy()).not.toThrow();
    } finally {
      meta.remove();
    }
  });

  it('handles environments without window.matchMedia cleanly', () => {
    const desc = Object.getOwnPropertyDescriptor(window, 'matchMedia');
    Object.defineProperty(window, 'matchMedia', { value: undefined, configurable: true, writable: true });
    try {
      const noMedia = new ThemeService();
      noMedia.restore();
      expect(noMedia.isDark()).toBeFalse();
      noMedia.ngOnDestroy();
    } finally {
      if (desc) {
        Object.defineProperty(window, 'matchMedia', desc);
      }
    }
  });
});
