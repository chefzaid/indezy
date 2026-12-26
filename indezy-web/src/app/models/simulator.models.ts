import { VehicleType } from './expense.models';

export type LegalStatus =
  | 'MICRO_BNC'
  | 'MICRO_BNC_CIPAV'
  | 'MICRO_BIC_SERVICES'
  | 'EI_IR'
  | 'EI_IS'
  | 'EURL_IS'
  | 'EURL_IR'
  | 'SARL_MINORITAIRE'
  | 'SASU_IS'
  | 'SASU_IR'
  | 'SELARL_IS'
  | 'SELAS_IS'
  | 'PORTAGE'
  | 'CAE'
  | 'CUMUL_MICRO_SASU'
  | 'CUMUL_PORTAGE_MICRO'
  | 'CUMUL_CDI_MICRO'
  | 'CUMUL_CDI_SASU'
  | 'HOLDING_SASU_IS'
  | 'HOLDING_EURL_IS';

export type TaxZoneRegime = 'NONE' | 'ZFRR' | 'ZFU_TE' | 'JEI';

export type OptimizationObjective =
  | 'MAX_NET_CASH'
  | 'MAX_TOTAL_WEALTH'
  | 'MAX_NET_SAFE_PROTECTION'
  | 'MAX_NET_UNDER_ARE';

export type AreMode = 'NONE' | 'MAINTIEN' | 'ARCE';

export interface HouseholdInput {
  married: boolean;
  children: number;
  spouseTaxableIncome: number;
  otherPersonalIncome: number;
  impatriateRegime: boolean;
  customPfuRate: number | null;
  applyCdhr: boolean;
  microVersementLiberatoire: boolean;
  rfrN2: number | null;
  useCustomPasRate: boolean;
  personalPasRate: number | null;
  cdiGrossAnnual: number;
}

export interface ExpensesInput {
  accountant: number;
  bankAndInsurance: number;
  cfe: number;
  saasAndHardware: number;
  officeAndCoworking: number;
  travelAndMeals: number;
  otherDeductible: number;
  subcontracting: number;
  kmPerYear: number;
  vehicleHorsepower: number;
  vehicleElectric: boolean;
  companyVehicleAnnualCost: number;
  companyVehicleAndCap: number | null;
  companyBikeLeaseAnnual: number;
  homeOfficeRentMonthly: number;
  homeOfficeUtilitiesAnnual: number;
  grandDeplacementDays: number;
  grandDeplacementParis: boolean;
  grandDeplacementMonthNumber: number;
  mealAloneDays: number;
  forceStatusOverhead: boolean;
  businessMealsAnnual: number;
  soloMealAvgTtc: number | null;
  telecomInternetAnnual: number;
  hardwareUnder500Annual: number;
  hardwareEquipmentPurchaseHt: number;
  hardwareAmortizationYears: number;
  trainingAnnual: number;
  vehicleType: VehicleType;
  companyVehiclePurchasePrice: number;
  companyVehicleCo2Grams: number;
  companyVehicleElectricEcoScore: boolean;
}

export interface RemunerationInput {
  salaryShare: number;
  distributeDividends: boolean;
  preferBaremeForDividends: boolean | null;
  shareCapital: number;
  ccaBalance: number;
  ccaInterestRate: number;
  accidentWorkRate: number;
  portageFeeRate: number;
  portageFeeMonthlyCap: number | null;
  portageExpenseShare: number;
  acreEligible: boolean;
  acreRateOverride: number | null;
  areDailyAmount: number;
  areRemainingDays: number;
  areMode: AreMode;
  hasEmployee: boolean;
  employeeAnnualGross: number;
}

export interface OptimizationsInput {
  mayCseEnabled: boolean;
  maySaasMonthly: number;
  mayBudgetAnnual: number;
  chequesCadeauxEvents: number;
  chequesCultureAnnual: number;
  titresRestaurantDays: number;
  cesuAnnual: number;
  ancvAnnual: number;
  fmdAnnual: number;
  transitPassAnnual: number;
  remoteDaysPerWeek: number;
  crecheAnnual: number;
  peeEmployerAbondement: number;
  percolEmployerAbondement: number;
  interessementAmount: number;
  ppvAmount: number;
  perIndividuelContribution: number;
  rachatTrimestresCount: number;
  rachatTrimestresCostPerQuarter: number;
  madelinMutuellePrevoyance: number;
  artPurchaseAnnual: number;
  mecenatAnnual: number;
  cirEligibleExpenses: number;
  ciiEligibleExpenses: number;
  trademarkRoyaltyRate: number;
  ipBoxEligibleProfit: number;
  holdingEnabled: boolean;
  holdingIntegrationFiscale: boolean;
  holdingOverheadAnnual: number;
  sciPurchasePrice: number;
  sciGrossYieldPercent: number;
  sciIsMode: boolean;
  usufruitAmount: number;
  personalNichesAmount: number;
  girardinAmount: number;
  perMadelinContribution: number;
  perUnusedCarryForward: number;
  donsPersonalAmount: number;
  donsColuche: boolean;
  usufruitDurationYears: number;
  usufruitGrossYieldPercent: number;
  treasuryYieldPercent: number;
  holdingOpCoStatus: LegalStatus;
}

export interface SimulationInput {
  taxYear: number;
  tjm: number;
  billedDays: number;
  forfaitRevenue: number;
  vatOptIn: boolean;
  status: LegalStatus;
  household: HouseholdInput;
  expenses: ExpensesInput;
  remuneration: RemunerationInput;
  optimizations: OptimizationsInput;
  activityYear: number;
  taxZone: TaxZoneRegime;
}

export interface FormulaLine {
  category: string;
  label: string;
  base: number;
  ratePercent: number | null;
  amount: number;
  reference: string;
}

export interface ComplianceAlert {
  severity: 'INFO' | 'WARNING' | 'RISK' | 'WARN' | 'ERROR';
  code: string;
  message: string;
  reference: string;
}

export interface SocialProtectionScore {
  retirementQuarters: number;
  estimatedAnnualPensionPoints: number;
  unemploymentCovered: boolean;
  dailyAllowancesCovered: boolean;
  pumaTriggered: boolean;
  pumaAmount: number;
}

export interface OptimizationDelta {
  code: string;
  label: string;
  netGainAnnual: number;
  eligible: boolean;
  note: string;
}

export interface PasSummary {
  effectiveIrRatePercent: number;
  appliedPasRatePercent: number;
  pasWithheldAnnual: number;
  actualIrAnnual: number;
  estimatedPasRegularization: number;
  customPasMode: boolean;
}

export interface ExpensesBreakdown {
  totalOperatingHt: number;
  totalDeductibleHt: number;
  hardwareAnnualAmortization: number;
  soloMealsDeductible: number;
  ikAmount: number;
  grandDeplacementAmount: number;
  homeOfficeReimbursed: number;
  taxFreeReimbursementsTotal: number;
  recoverableVatAnnual: number;
  lostVatInMicroAnnual: number;
  estimatedTaxSavingsAnnual: number;
  realNetPersonalCostAnnual: number;
  taxFundedPercent: number;
}

export interface RecommendedLever {
  code: string;
  label: string;
  fieldKey: string;
  suggestedAmount: number;
  estimatedNetGainAnnual: number;
  rationale: string;
  reference: string;
}

export interface LeversAnalysis {
  activeLeverDeltas: OptimizationDelta[];
  recommendedLevers: RecommendedLever[];
}

export interface VehicleComparison {
  ikAnnualAmount: number;
  ikNetWealthImpact: number;
  companyVehicleAnnualCost: number;
  companyVehicleAndReintegration: number;
  companyVehicleTvs: number;
  companyVehicleTaxableAen: number;
  companyVehicleNetWealthImpact: number;
  recommended: 'IK' | 'COMPANY_VEHICLE';
  annualAdvantage: number;
  trail: FormulaLine[];
}

export interface SweepPoint {
  salarySharePercent: number;
  salaryGross: number;
  dividendsGross: number;
  netImmediateCashAnnual: number;
  totalNetWealthAnnual: number;
  socialAndTaxesTotal: number;
  pumaTax: number;
  retirementQuarters: number;
}

export interface SweepMarker {
  code: string;
  label: string;
  salarySharePercent: number;
}

export interface SweepResponse {
  status: LegalStatus;
  points: SweepPoint[];
  markers: SweepMarker[];
  optimalWealthSharePercent: number;
  optimalSafeSharePercent: number;
}

export interface CrossoverSeries {
  status: LegalStatus;
  netCashByRevenue: number[];
  totalWealthByRevenue: number[];
}

export interface CrossoverResponse {
  revenuePointsHt: number[];
  series: CrossoverSeries[];
  bestStatusByRevenue: LegalStatus[];
}

export interface SimulationResult {
  status: LegalStatus;
  taxYear: number;
  annualRevenueHt: number;
  operatingExpenses: number;
  socialContributions: number;
  corporateTax: number;
  incomeTax: number;
  flatTaxAndPs: number;
  pumaTax: number;
  netImmediateCashAnnual: number;
  netImmediateCashMonthly: number;
  taxFreePerksAnnual: number;
  retirementAndSavingsAnnual: number;
  retainedCompanyCashAnnual: number;
  totalNetWealthAnnual: number;
  effectiveRetentionPercent: number;
  cdiEquivalentGrossAnnual: number;
  salaryGross: number;
  salaryNetBeforeIr: number;
  dividendsGross: number;
  dividendsNet: number;
  socialProtection: SocialProtectionScore;
  pasSummary?: PasSummary;
  expensesBreakdown?: ExpensesBreakdown;
  formulaTrail: FormulaLine[];
  alerts: ComplianceAlert[];
  optimizationDeltas: OptimizationDelta[];
}

export interface ComparisonResponse {
  taxYear: number;
  results: SimulationResult[];
  bestByCash: LegalStatus | null;
  bestByWealth: LegalStatus | null;
}

export interface OptimizeResponse {
  objective: OptimizationObjective;
  optimalSalaryShare: number;
  optimalBaremeDividends: boolean;
  baseline: SimulationResult;
  optimized: SimulationResult;
  wealthGainAnnual: number;
}

export interface StatusTjm {
  status: LegalStatus;
  requiredTjm: number;
  requiredAnnualCaHt: number;
  effectiveRetentionPercent: number;
}

export interface ReverseTjmResult {
  targetNetMonthly: number;
  billedDays: number;
  byStatus: StatusTjm[];
}

export interface AreArceComparison {
  horizonMonths: number;
  arceGrossCapital: number;
  arceNetCashTotal: number;
  arceReliquatRights: number;
  maintienAreReceived: number;
  maintienCorporateRetained: number;
  maintienTotalWealth: number;
  arceTotalWealth: number;
  recommended: 'MAINTIEN' | 'MAINTIEN_ARE' | 'ARCE';
  arceTrail: FormulaLine[];
  maintienTrail: FormulaLine[];
  alerts: ComplianceAlert[];
}

export interface StaffRoiResult {
  employeeGrossAnnual: number;
  employeeTotalEmployerCost: number;
  unlockedPerksAndSavings: number;
  unlockedTaxSavings: number;
  netFinancialImpact: number;
  netPositive: boolean;
  trail: FormulaLine[];
}

export interface HoldingProjection {
  operatingProfitBeforeIs: number;
  operatingIs: number;
  upstreamDividend: number;
  holdingQpfcTax: number;
  holdingOverhead: number;
  netCashInHolding: number;
  personalIfDistributedNow: number;
  holdingTaxDeferralGain: number;
  breakEvenSurplus: number;
  sciYear1Cashflow: number;
  sci10YrEquity: number;
  trail: FormulaLine[];
  alerts: ComplianceAlert[];
}

export interface MultiYearStep {
  yearOffset: number;
  status: LegalStatus;
  tjm: number;
  billedDays: number;
  acreEligible: boolean;
  areMode: AreMode;
}

export interface YearProjection {
  calendarYear: number;
  status: LegalStatus;
  annualRevenueHt: number;
  netImmediateCash: number;
  perksAndSavings: number;
  retainedCash: number;
  totalWealthYear: number;
  cumulativeWealth: number;
  retirementQuarters: number;
}

export interface MultiYearProjection {
  years: YearProjection[];
  cumulativeCash: number;
  cumulativeRetained: number;
  cumulativePerksAndSavings: number;
  cumulativeTotalWealth: number;
  totalRetirementQuarters: number;
  alerts?: ComplianceAlert[];
}

export interface PrefillResponse {
  tjm: number;
  billedDays: number;
  annualExpenses: number;
  kmPerYear: number;
  vehicleHorsepower: number;
  vehicleElectric: boolean;
  legalForm: string | null;
  vatExempt: boolean;
  accidentWorkRate: number;
}

export interface SimulationScenario {
  id: number;
  name: string;
  description: string | null;
  taxYear: number;
  favorite: boolean;
  input: SimulationInput;
  createdAt: string;
  updatedAt: string;
  version: number;
}

export interface ScenarioRequest {
  name: string;
  description: string | null;
  taxYear: number;
  favorite: boolean;
  input: SimulationInput;
  version?: number;
}

export interface AiReviewResponse {
  summary: string;
  traps: string[];
  cpaQuestions: string[];
  nextActions: string[];
}

export const ALL_LEGAL_STATUSES: readonly LegalStatus[] = [
  'MICRO_BNC',
  'MICRO_BNC_CIPAV',
  'MICRO_BIC_SERVICES',
  'EI_IR',
  'EI_IS',
  'EURL_IS',
  'EURL_IR',
  'SARL_MINORITAIRE',
  'SASU_IS',
  'SASU_IR',
  'SELARL_IS',
  'SELAS_IS',
  'PORTAGE',
  'CAE',
  'CUMUL_MICRO_SASU',
  'CUMUL_PORTAGE_MICRO',
  'CUMUL_CDI_MICRO',
  'CUMUL_CDI_SASU',
  'HOLDING_SASU_IS',
  'HOLDING_EURL_IS'
];

export const CORE_COMPARE_STATUSES: readonly LegalStatus[] = [
  'MICRO_BNC',
  'EURL_IS',
  'SASU_IS',
  'PORTAGE',
  'EI_IR',
  'EURL_IR',
  'SASU_IR',
  'HOLDING_SASU_IS'
];

export const TAX_ZONE_REGIMES: readonly TaxZoneRegime[] = ['NONE', 'ZFRR', 'ZFU_TE', 'JEI'];

export function defaultSimulationInput(taxYear = 2026): SimulationInput {
  return {
    taxYear,
    tjm: 600,
    billedDays: 210,
    forfaitRevenue: 0,
    vatOptIn: true,
    status: 'SASU_IS',
    activityYear: 3,
    taxZone: 'NONE',
    household: {
      married: false,
      children: 0,
      spouseTaxableIncome: 0,
      otherPersonalIncome: 0,
      impatriateRegime: false,
      customPfuRate: null,
      applyCdhr: false,
      microVersementLiberatoire: false,
      rfrN2: null,
      useCustomPasRate: false,
      personalPasRate: null,
      cdiGrossAnnual: 0
    },
    expenses: {
      accountant: 2400,
      bankAndInsurance: 1200,
      cfe: 600,
      saasAndHardware: 2400,
      officeAndCoworking: 0,
      travelAndMeals: 1200,
      otherDeductible: 0,
      subcontracting: 0,
      kmPerYear: 0,
      vehicleHorsepower: 5,
      vehicleElectric: false,
      companyVehicleAnnualCost: 0,
      companyVehicleAndCap: null,
      companyBikeLeaseAnnual: 0,
      homeOfficeRentMonthly: 0,
      homeOfficeUtilitiesAnnual: 0,
      grandDeplacementDays: 0,
      grandDeplacementParis: true,
      grandDeplacementMonthNumber: 1,
      mealAloneDays: 0,
      forceStatusOverhead: false,
      businessMealsAnnual: 0,
      soloMealAvgTtc: 16,
      telecomInternetAnnual: 0,
      hardwareUnder500Annual: 0,
      hardwareEquipmentPurchaseHt: 0,
      hardwareAmortizationYears: 3,
      trainingAnnual: 0,
      vehicleType: 'CAR',
      companyVehiclePurchasePrice: 0,
      companyVehicleCo2Grams: 0,
      companyVehicleElectricEcoScore: true
    },
    remuneration: {
      salaryShare: 0.55,
      distributeDividends: true,
      preferBaremeForDividends: null,
      shareCapital: 1000,
      ccaBalance: 0,
      ccaInterestRate: 0,
      accidentWorkRate: 1.0,
      portageFeeRate: 5.0,
      portageFeeMonthlyCap: null,
      portageExpenseShare: 0.08,
      acreEligible: false,
      acreRateOverride: null,
      areDailyAmount: 0,
      areRemainingDays: 0,
      areMode: 'NONE',
      hasEmployee: false,
      employeeAnnualGross: 0
    },
    optimizations: {
      mayCseEnabled: false,
      maySaasMonthly: 25,
      mayBudgetAnnual: 0,
      chequesCadeauxEvents: 0,
      chequesCultureAnnual: 0,
      titresRestaurantDays: 0,
      cesuAnnual: 0,
      ancvAnnual: 0,
      fmdAnnual: 0,
      transitPassAnnual: 0,
      remoteDaysPerWeek: 0,
      crecheAnnual: 0,
      peeEmployerAbondement: 0,
      percolEmployerAbondement: 0,
      interessementAmount: 0,
      ppvAmount: 0,
      perIndividuelContribution: 0,
      rachatTrimestresCount: 0,
      rachatTrimestresCostPerQuarter: 4500,
      madelinMutuellePrevoyance: 0,
      artPurchaseAnnual: 0,
      mecenatAnnual: 0,
      cirEligibleExpenses: 0,
      ciiEligibleExpenses: 0,
      trademarkRoyaltyRate: 0,
      ipBoxEligibleProfit: 0,
      holdingEnabled: false,
      holdingIntegrationFiscale: false,
      holdingOverheadAnnual: 2500,
      sciPurchasePrice: 0,
      sciGrossYieldPercent: 6.0,
      sciIsMode: true,
      usufruitAmount: 0,
      personalNichesAmount: 0,
      girardinAmount: 0,
      perMadelinContribution: 0,
      perUnusedCarryForward: 0,
      donsPersonalAmount: 0,
      donsColuche: false,
      usufruitDurationYears: 10,
      usufruitGrossYieldPercent: 5.5,
      treasuryYieldPercent: 0,
      holdingOpCoStatus: 'SASU_IS'
    }
  };
}
