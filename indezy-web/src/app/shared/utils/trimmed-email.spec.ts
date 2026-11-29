import { FormControl, Validators } from '@angular/forms';
import { trimmed, trimmedEmail } from './trimmed-email';

describe('trimmedEmail', () => {
  const validate = (value: unknown) => trimmedEmail(new FormControl(value));

  it('accepts an address with surrounding spaces, and no address', () => {
    expect(validate(' bob@acme.fr ')).toBeNull();
    expect(validate('bob@acme.fr')).toBeNull();
    expect(validate('')).toBeNull();
    expect(validate(null)).toBeNull();
  });

  it('refuses what is not an address', () => {
    expect(validate(' bob ')).toEqual({ email: true });
    expect(validate('bob @acme.fr')).toEqual({ email: true });
  });
});

describe('trimmed', () => {
  it('runs a validator on the value without its surrounding spaces', () => {
    const noSpaces = trimmed(Validators.pattern(/^\S+$/));
    expect(noSpaces(new FormControl(' bob@acme.fr '))).toBeNull();
    expect(noSpaces(new FormControl('bob @acme.fr'))).not.toBeNull();
    expect(trimmed(Validators.required)(new FormControl('   '))).toEqual({ required: true });
    expect(trimmed(Validators.required)(new FormControl(4))).toBeNull();
  });
});
