import { AbstractControl, FormControl, ValidationErrors, ValidatorFn, Validators } from '@angular/forms';

/** The validator run on the value without its surrounding spaces, which the form trims before saving. */
export function trimmed(validator: ValidatorFn): ValidatorFn {
  return (control: AbstractControl): ValidationErrors | null =>
    validator(new FormControl(typeof control.value === 'string' ? control.value.trim() : control.value));
}

/**
 * `Validators.email` on the value without its surrounding spaces, which the form trims before saving: an address pasted
 * with a stray space is accepted instead of reported invalid.
 */
export function trimmedEmail(control: AbstractControl): ValidationErrors | null {
  return trimmed(Validators.email)(control);
}
