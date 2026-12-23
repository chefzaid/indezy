export interface CashflowItem {
  kind: string;
  label: string;
  expectedOn: string;
  amount: number;
  inflow: boolean;
  reference?: string | null;
}

export interface CashflowMonth {
  month: string;
  cashIn: number;
  invoicesIn: number;
  projectedBillingIn: number;
  taxOut: number;
  contributionsOut: number;
  expensesOut: number;
  remunerationOut: number;
  netCashflow: number;
  endingBalance: number;
  items: CashflowItem[];
}

export interface TaxReserve {
  vatCollectedPending: number;
  vatDeductiblePending: number;
  netVatReserve: number;
  accruedContributions: number;
  upcomingTaxes90d: number;
  totalTaxReserve: number;
  safeToPayYourself: number;
}

export interface CashflowForecast {
  months: number;
  generatedOn: string;
  legalForm?: string | null;
  vatExempt: boolean;
  startingBalance: number;
  netCashNext30d: number;
  netCashNext90d: number;
  minProjectedBalance: number;
  minBalanceMonth: string;
  runwayMonths: number;
  taxReserve: TaxReserve;
  timeline: CashflowMonth[];
}

export interface CashflowSimulationRequest {
  startingBalance: number;
  months: number;
  dailyRateOverride: number | null;
  renewalShiftMonths: number;
  benchWeeks: number;
  vacationWeeks: number;
  plannedLargeExpense: number;
  plannedExpenseMonth: string | null;
  monthlyRemunerationDraw: number;
}

export interface CashflowSimulationResponse {
  baseline: CashflowForecast;
  simulated: CashflowForecast;
  endBalanceDelta: number;
  runwayDeltaMonths: number;
}
