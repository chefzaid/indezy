import { TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DEFAULT_OPTIONS, MatDialogConfig } from '@angular/material/dialog';
import { appConfig } from './app.config';

describe('appConfig', () => {
  it('preserves MatDialogConfig accessibility and backdrop defaults alongside maxWidth', () => {
    const provider = appConfig.providers.find(
      p => typeof p === 'object' && p !== null && 'provide' in p && p.provide === MAT_DIALOG_DEFAULT_OPTIONS
    ) as { useValue: MatDialogConfig } | undefined;

    expect(provider).toBeDefined();
    expect(provider!.useValue.role).toBe('dialog');
    expect(provider!.useValue.hasBackdrop).toBeTrue();
    expect(provider!.useValue.autoFocus).toBe('first-tabbable');
    expect(provider!.useValue.restoreFocus).toBeTrue();
    expect(provider!.useValue.closeOnNavigation).toBeTrue();
    expect(provider!.useValue.maxWidth).toBe('95vw');
  });

  it('configures root providers without error', () => {
    TestBed.configureTestingModule({ providers: [MAT_DIALOG_DEFAULT_OPTIONS] });
    expect(appConfig.providers.length).toBeGreaterThan(5);
  });
});
