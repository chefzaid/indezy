import { FormBuilder, FormGroup, Validators } from '@angular/forms';
import { DEFAULT_DAYS_PER_YEAR, ProjectStatus, isRefusedStatus } from '../../../models';
import { trimmed } from '../../../shared/utils/trimmed-email';

/** Builds the reactive form group for creating/editing a mission/opportunity. */
export function buildProjectFormGroup(fb: FormBuilder, rateMax: number, monthsMax: number): FormGroup {
  return fb.group({
    role: ['', [trimmed(Validators.required), trimmed(Validators.minLength(2)), Validators.maxLength(255)]],
    description: [''],
    techStack: [''],
    pricingKind: ['REGIE'],
    fixedBudget: ['', [Validators.min(1), Validators.max(10_000_000), Validators.pattern('^[0-9]+$')]],
    dailyRate: ['', [Validators.required, Validators.min(0), Validators.max(rateMax), Validators.pattern('^[0-9]+$')]],
    clientDailyRate: ['', [Validators.min(1), Validators.max(rateMax)]],
    askedDailyRate: ['', [Validators.min(1), Validators.max(rateMax)]],
    offeredDailyRate: ['', [Validators.min(1), Validators.max(rateMax)]],
    workMode: [''],
    remoteDaysPerMonth: ['', [Validators.min(0), Validators.max(31)]],
    onsiteDaysPerMonth: ['', [Validators.min(0), Validators.max(31)]],
    advantages: [''],
    startDate: [''],
    durationInMonths: ['', [Validators.min(1), Validators.max(monthsMax)]],
    orderRenewalInMonths: ['', [Validators.min(0), Validators.max(monthsMax)]],
    nonSolicitationMonths: ['', [Validators.min(1), Validators.max(36), Validators.pattern('^[0-9]+$')]],
    workAddress: ['', [Validators.maxLength(255)]],
    daysPerYear: [DEFAULT_DAYS_PER_YEAR, [Validators.min(1), Validators.max(366)]],
    link: ['', Validators.maxLength(1000)],
    personalRating: [''],
    notes: [''],
    isFavorite: [false],
    status: [ProjectStatus.CONTACT, Validators.required],
    lostReason: [null],
    clientId: [null, Validators.required],
    middlemanId: [null],
    sourceId: [null],
    seasonId: [null]
  });
}

/** Builds the optional inline recruiter-contact reactive form group. */
export function buildProjectContactFormGroup(fb: FormBuilder): FormGroup {
  return fb.group({
    firstName: ['', [Validators.maxLength(80)]],
    lastName: ['', [Validators.maxLength(80)]],
    email: ['', [Validators.email, Validators.maxLength(150)]],
    phone: ['', [Validators.maxLength(40)]],
    jobTitle: ['', [Validators.maxLength(120)]]
  });
}

/** Clears lost reason when the opportunity moves out of a refused status. */
export function syncLostReasonForStatus(form: FormGroup, status: ProjectStatus): void {
  if (!isRefusedStatus(status)) {
    form.get('lostReason')?.setValue(null, { emitEvent: false });
  }
}

/** Clears hidden location/remote fields when switching work mode so stale values are not submitted. */
export function clearHiddenWorkModeFields(form: FormGroup, mode: string | null): void {
  if (mode === 'REMOTE') {
    form.patchValue({ remoteDaysPerMonth: '', onsiteDaysPerMonth: '', workAddress: '' }, { emitEvent: false });
  } else if (mode === 'ONSITE') {
    form.patchValue({ remoteDaysPerMonth: '', onsiteDaysPerMonth: '' }, { emitEvent: false });
  }
}

/** Switches validation between daily-rate (REGIE) and fixed-price (FORFAIT) missions. */
export function applyPricingKindValidators(form: FormGroup, kind: 'REGIE' | 'FORFAIT' | null, rateMax: number): void {
  const dailyRate = form.get('dailyRate');
  const fixedBudget = form.get('fixedBudget');
  if (kind === 'FORFAIT') {
    dailyRate?.setValidators([Validators.min(0), Validators.max(rateMax), Validators.pattern('^[0-9]+$')]);
    fixedBudget?.setValidators([Validators.required, Validators.min(1), Validators.max(10_000_000), Validators.pattern('^[0-9]+$')]);
  } else {
    dailyRate?.setValidators([Validators.required, Validators.min(0), Validators.max(rateMax), Validators.pattern('^[0-9]+$')]);
    fixedBudget?.setValidators([Validators.min(1), Validators.max(10_000_000), Validators.pattern('^[0-9]+$')]);
    fixedBudget?.setValue(null, { emitEvent: false });
  }
  dailyRate?.updateValueAndValidity({ emitEvent: false });
  fixedBudget?.updateValueAndValidity({ emitEvent: false });
}
