import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { SimulationInput } from '../../models';
import { mapWorkspaceLegalForm } from './simulator-presets';
import type { SimulatorEngineHost } from './simulator-engine.runner';

export function runWorkspacePrefill(
  host: SimulatorEngineHost,
  onAfterPrefill: () => void
): void {
  host.prefilling = true;
  host.cdr.markForCheck();
  host.api.prefill().pipe(takeUntilDestroyed(host.destroyRef)).subscribe({
    next: p => {
      host.prefilling = false;
      const hasWorkspaceExpenses = (p.annualExpenses || 0) > 0;
      host.input = {
        ...host.input,
        tjm: p.tjm || host.input.tjm,
        billedDays: p.billedDays || host.input.billedDays,
        vatOptIn: !p.vatExempt,
        status: mapWorkspaceLegalForm(p.legalForm) ?? host.input.status,
        expenses: {
          ...host.input.expenses,
          accountant: hasWorkspaceExpenses ? 0 : host.input.expenses.accountant,
          bankAndInsurance: hasWorkspaceExpenses ? 0 : host.input.expenses.bankAndInsurance,
          cfe: hasWorkspaceExpenses ? 0 : host.input.expenses.cfe,
          saasAndHardware: hasWorkspaceExpenses ? 0 : host.input.expenses.saasAndHardware,
          travelAndMeals: hasWorkspaceExpenses ? 0 : host.input.expenses.travelAndMeals,
          otherDeductible: p.annualExpenses || host.input.expenses.otherDeductible,
          kmPerYear: p.kmPerYear || 0,
          vehicleHorsepower: p.vehicleHorsepower || 5,
          vehicleElectric: p.vehicleElectric
        },
        remuneration: {
          ...host.input.remuneration,
          accidentWorkRate: p.accidentWorkRate || 1.0
        }
      };
      host.daysPerMonth = Math.max(
        0,
        Math.min(31, Math.round((host.input.billedDays || 0) / Math.max(1, host.monthsPerYear)))
      );
      host.notifications.success('simulators.prefillSuccess');
      onAfterPrefill();
      host.cdr.markForCheck();
    },
    error: () => {
      host.prefilling = false;
      host.notifications.error('simulators.prefillError');
      host.cdr.markForCheck();
    }
  });
}

export function runHoldingSimulation(host: SimulatorEngineHost): Subscription {
  host.loadingHolding = true;
  host.cdr.markForCheck();
  return host.api.holding(host.input).pipe(takeUntilDestroyed(host.destroyRef)).subscribe({
    next: res => {
      host.holdingResult = res;
      host.loadingHolding = false;
      host.cdr.markForCheck();
    },
    error: () => {
      host.loadingHolding = false;
      host.notifications.error('simulators.computeError');
      host.cdr.markForCheck();
    }
  });
}

export function runReverseSimulation(host: SimulatorEngineHost): Subscription {
  host.loadingReverse = true;
  host.cdr.markForCheck();
  return host.api.reverse(host.input, host.targetNetMonthly)
    .pipe(takeUntilDestroyed(host.destroyRef))
    .subscribe({
      next: res => {
        host.reverseResult = res;
        host.loadingReverse = false;
        host.cdr.markForCheck();
      },
      error: () => {
        host.loadingReverse = false;
        host.notifications.error('simulators.computeError');
        host.cdr.markForCheck();
      }
    });
}

export function runAreArceSimulation(host: SimulatorEngineHost): Subscription {
  host.loadingAre = true;
  const effectiveInput: SimulationInput = {
    ...host.input,
    remuneration: {
      ...host.input.remuneration,
      areDailyAmount: host.input.remuneration.areDailyAmount > 0 ? host.input.remuneration.areDailyAmount : 75,
      areRemainingDays: host.input.remuneration.areRemainingDays > 0 ? host.input.remuneration.areRemainingDays : 540
    }
  };
  host.cdr.markForCheck();
  return host.api.areArce(effectiveInput, host.areHorizonMonths)
    .pipe(takeUntilDestroyed(host.destroyRef))
    .subscribe({
      next: res => {
        host.areResult = res;
        host.loadingAre = false;
        host.cdr.markForCheck();
      },
      error: () => {
        host.loadingAre = false;
        host.notifications.error('simulators.computeError');
        host.cdr.markForCheck();
      }
    });
}

export function runStaffRoiSimulation(host: SimulatorEngineHost): Subscription {
  host.loadingStaff = true;
  const effectiveInput: SimulationInput = {
    ...host.input,
    remuneration: {
      ...host.input.remuneration,
      hasEmployee: true,
      employeeAnnualGross: host.input.remuneration.employeeAnnualGross > 0
        ? host.input.remuneration.employeeAnnualGross
        : 6000
    }
  };
  host.cdr.markForCheck();
  return host.api.staffRoi(effectiveInput).pipe(takeUntilDestroyed(host.destroyRef)).subscribe({
    next: res => {
      host.staffRoiResult = res;
      host.loadingStaff = false;
      host.cdr.markForCheck();
    },
    error: () => {
      host.loadingStaff = false;
      host.notifications.error('simulators.computeError');
      host.cdr.markForCheck();
    }
  });
}

export function runMultiYearSimulation(host: SimulatorEngineHost): Subscription {
  host.loadingProjection = true;
  host.cdr.markForCheck();
  return host.api.project(host.input, host.multiYearSteps)
    .pipe(takeUntilDestroyed(host.destroyRef))
    .subscribe({
      next: res => {
        host.multiYearResult = res;
        host.loadingProjection = false;
        host.cdr.markForCheck();
      },
      error: () => {
        host.loadingProjection = false;
        host.notifications.error('simulators.computeError');
        host.cdr.markForCheck();
      }
    });
}
