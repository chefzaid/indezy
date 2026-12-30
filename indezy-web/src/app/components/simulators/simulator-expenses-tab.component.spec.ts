import { TestBed } from '@angular/core/testing';
import { TranslateModule } from '@ngx-translate/core';
import { SimulationInput } from '../../models';
import { SimulatorExpensesTabComponent } from './simulator-expenses-tab.component';

function sampleInput(): SimulationInput {
  return {
    taxYear: 2026,
    status: 'SASU_IS',
    tjm: 650,
    billedDays: 210,
    vatOptIn: true,
    remuneration: {
      salaryAnnualNetTarget: 0,
      salaryGrossAnnual: 36000,
      dividendsAnnual: 15000,
      eurlShareCapital: 1000,
      preferSalaryOverDividends: false,
      acreEligible: false,
      portageManagementFeePercent: 7,
      autoOptimize: false
    },
    household: {
      maritalStatus: 'SINGLE',
      fiscalParts: 1,
      otherHouseholdIncomeNet: 0,
      microVersementLiberatoire: false,
      dividendFlatTax: true,
      hasOtherSocialCoverage: false,
      pensionRegime: 'CIPAV',
      areMode: 'NONE',
      areDailyNet: 0,
      areRemainingDays: 0
    },
    expenses: {
      accountant: 2400,
      bankAndInsurance: 600,
      cfe: 500,
      saasAndHardware: 1200,
      telecomInternetAnnual: 600,
      officeAndCoworking: 0,
      travelAndMeals: 0,
      businessMealsAnnual: 1200,
      hardwareUnder500Annual: 600,
      hardwareEquipmentPurchaseHt: 3000,
      hardwareAmortizationYears: 3,
      trainingAnnual: 0,
      subcontracting: 0,
      otherDeductible: 0,
      homeOfficeUtilitiesAnnual: 600,
      homeOfficeRentMonthly: 0,
      mealAloneDays: 100,
      mealAloneAvgTtc: 14,
      vehicleType: 'CAR',
      kmPerYear: 5000,
      vehicleHorsepower: 5,
      vehicleElectric: false,
      companyVehicleAnnualCost: 0,
      companyVehiclePurchasePrice: 0,
      companyVehicleCo2Grams: 0,
      companyVehicleElectricEcoScore: false,
      companyBikeLeaseAnnual: 0,
      grandDeplacementDays: 0,
      grandDeplacementParis: false,
      forceStatusOverhead: false
    },
    optimizations: {
      madelinMutuellePrevoyance: 0,
      perContribution: 0,
      peeContribution: 0,
      percoContribution: 0,
      cesuPrepaidAnnual: 0,
      holidayVouchersAnnual: 0,
      mealVouchersDays: 0,
      mealVouchersFaceValue: 0,
      giftVouchersAnnual: 0,
      mobilityPackageAnnual: 0,
      internetPhoneCompanyPaid: 0,
      homeOfficeAreaPercent: 0
    }
  } as unknown as SimulationInput;
}

describe('SimulatorExpensesTabComponent', () => {
  it('computes hardware amortization preview and converts monthly/annual expense inputs', () => {
    TestBed.configureTestingModule({
      imports: [SimulatorExpensesTabComponent, TranslateModule.forRoot()]
    });
    const fixture = TestBed.createComponent(SimulatorExpensesTabComponent);
    const component = fixture.componentInstance;
    component.input = sampleInput();
    component.allStatuses = ['MICRO_BNC', 'EURL_IS', 'SASU_IS'];
    component.vehicleTypes = ['CAR', 'MOTORCYCLE', 'MOPED'];
    fixture.detectChanges();

    expect(component.hardwareAmortPreview).toBe(1000);
    component.input.expenses.hardwareAmortizationYears = 0;
    expect(component.hardwareAmortPreview).toBe(1000); // falls back to 3 years
    component.input.expenses.hardwareEquipmentPurchaseHt = -100;
    expect(component.hardwareAmortPreview).toBe(0);

    // Annual mode read/write
    const recomputeSpy = spyOn(component.recompute, 'emit');
    component.expensePeriodMode = 'annual';
    expect(component.expVal('accountant')).toBe(2400);
    component.setExpVal('accountant', 3000);
    expect(component.input.expenses.accountant).toBe(3000);
    expect(recomputeSpy).toHaveBeenCalledTimes(1);

    // Monthly mode read/write + negative/NaN clamping
    component.expensePeriodMode = 'monthly';
    expect(component.expVal('accountant')).toBe(250);
    component.setExpVal('saasAndHardware', 150);
    expect(component.input.expenses.saasAndHardware).toBe(1800);
    component.setExpVal('cfe', -50);
    expect(component.input.expenses.cfe).toBe(0);
    component.setExpVal('otherDeductible', Number.NaN);
    expect(component.input.expenses.otherDeductible).toBe(0);
    expect(recomputeSpy).toHaveBeenCalledTimes(4);
  });
});
