import { LegalStatus, SimulationInput } from '../../models';

export interface SimulatorPreset {
  id: string;
  labelKey: string;
  apply: (base: SimulationInput) => SimulationInput;
}

export const SIMULATOR_PRESETS: readonly SimulatorPreset[] = [
  {
    id: 'micro-acre',
    labelKey: 'simulators.presets.microAcre',
    apply: base => ({
      ...base,
      tjm: 450,
      billedDays: 160,
      status: 'MICRO_BNC',
      remuneration: { ...base.remuneration, acreEligible: true, areMode: 'NONE' }
    })
  },
  {
    id: 'sasu-are',
    labelKey: 'simulators.presets.sasuAre',
    apply: base => ({
      ...base,
      tjm: 650,
      billedDays: 210,
      status: 'SASU_IS',
      remuneration: {
        ...base.remuneration,
        salaryShare: 0,
        distributeDividends: false,
        acreEligible: true,
        areDailyAmount: 75,
        areRemainingDays: 540,
        areMode: 'MAINTIEN'
      }
    })
  },
  {
    id: 'sasu-arce',
    labelKey: 'simulators.presets.sasuArce',
    apply: base => ({
      ...base,
      tjm: 650,
      billedDays: 210,
      status: 'SASU_IS',
      remuneration: {
        ...base.remuneration,
        salaryShare: 0.45,
        distributeDividends: true,
        acreEligible: true,
        areDailyAmount: 75,
        areRemainingDays: 540,
        areMode: 'ARCE'
      }
    })
  },
  {
    id: 'eurl-madelin',
    labelKey: 'simulators.presets.eurlMadelin',
    apply: base => ({
      ...base,
      tjm: 650,
      billedDays: 210,
      status: 'EURL_IS',
      remuneration: { ...base.remuneration, salaryShare: 0.85, distributeDividends: true },
      optimizations: {
        ...base.optimizations,
        cesuAnnual: 2591,
        perIndividuelContribution: 6000,
        madelinMutuellePrevoyance: 3600
      }
    })
  },
  {
    id: 'portage-may-pee',
    labelKey: 'simulators.presets.portageMayPee',
    apply: base => ({
      ...base,
      tjm: 680,
      billedDays: 205,
      status: 'PORTAGE',
      expenses: { ...base.expenses, grandDeplacementDays: 80, grandDeplacementParis: true },
      optimizations: {
        ...base.optimizations,
        mayCseEnabled: true,
        maySaasMonthly: 0,
        mayBudgetAnnual: 3000,
        chequesCadeauxEvents: 4,
        chequesCultureAnnual: 500,
        titresRestaurantDays: 180,
        cesuAnnual: 2591,
        peeEmployerAbondement: 3500,
        percolEmployerAbondement: 4000
      }
    })
  },
  {
    id: 'sasu-spouse',
    labelKey: 'simulators.presets.sasuSpouse',
    apply: base => ({
      ...base,
      tjm: 750,
      billedDays: 210,
      status: 'SASU_IS',
      household: { ...base.household, married: true, spouseTaxableIncome: 12000 },
      remuneration: {
        ...base.remuneration,
        salaryShare: 0.35,
        hasEmployee: true,
        employeeAnnualGross: 6000
      },
      optimizations: {
        ...base.optimizations,
        mayCseEnabled: true,
        maySaasMonthly: 25,
        mayBudgetAnnual: 3000,
        chequesCadeauxEvents: 4,
        titresRestaurantDays: 180,
        cesuAnnual: 2591,
        peeEmployerAbondement: 3800,
        percolEmployerAbondement: 6500,
        interessementAmount: 8000
      }
    })
  },
  {
    id: 'cumul-micro-sasu',
    labelKey: 'simulators.presets.cumulMicroSasu',
    apply: base => ({
      ...base,
      tjm: 750,
      billedDays: 215,
      status: 'CUMUL_MICRO_SASU'
    })
  },
  {
    id: 'holding-sci',
    labelKey: 'simulators.presets.holdingSci',
    apply: base => ({
      ...base,
      tjm: 900,
      billedDays: 215,
      status: 'HOLDING_SASU_IS',
      remuneration: { ...base.remuneration, salaryShare: 0.25, distributeDividends: true },
      optimizations: {
        ...base.optimizations,
        holdingEnabled: true,
        holdingIntegrationFiscale: false,
        holdingOverheadAnnual: 2500,
        sciPurchasePrice: 280000,
        sciGrossYieldPercent: 6.5,
        sciIsMode: true
      }
    })
  },
  {
    id: 'cdi-sasu',
    labelKey: 'simulators.presets.cdiSasu',
    apply: base => ({
      ...base,
      tjm: 600,
      billedDays: 60,
      status: 'CUMUL_CDI_SASU',
      household: { ...base.household, cdiGrossAnnual: 60000 },
      remuneration: { ...base.remuneration, salaryShare: 0, distributeDividends: true }
    })
  },
  {
    id: 'selas-liberal',
    labelKey: 'simulators.presets.selasLiberal',
    apply: base => ({
      ...base,
      tjm: 750,
      billedDays: 210,
      status: 'SELAS_IS',
      remuneration: { ...base.remuneration, salaryShare: 0.65, shareCapital: 10000 }
    })
  },
  {
    id: 'zfrr-rural',
    labelKey: 'simulators.presets.zfrrRural',
    apply: base => ({
      ...base,
      tjm: 650,
      billedDays: 210,
      status: 'SASU_IS',
      activityYear: 1,
      taxZone: 'ZFRR'
    })
  }
];

/** Maps a workspace profile legal form enum string into the simulator's default LegalStatus. */
export function mapWorkspaceLegalForm(legalForm: string | null): LegalStatus | null {
  switch (legalForm) {
    case 'MICRO_ENTREPRISE':
      return 'MICRO_BNC';
    case 'EI':
      return 'EI_IR';
    case 'EURL':
      return 'EURL_IS';
    case 'SASU':
    case 'SAS':
      return 'SASU_IS';
    case 'SARL':
      return 'SARL_MINORITAIRE';
    case 'PORTAGE':
      return 'PORTAGE';
    default:
      return null;
  }
}

const LEVER_TOOLTIP_KEYS: Readonly<Record<string, string>> = {
  IK: 'simulators.tooltips.kmPerYear',
  COMPANY_BIKE: 'simulators.tooltips.companyBike',
  COMPANY_VEHICLE: 'simulators.tooltips.companyVehicle',
  GRAND_DEPLACEMENT: 'simulators.tooltips.grandDeplacement',
  CESU: 'simulators.tooltips.cesu',
  ANCV: 'simulators.tooltips.ancv',
  FMD: 'simulators.tooltips.fmd',
  MAY_CSE: 'simulators.tooltips.mayCse',
  CRECHE: 'simulators.tooltips.creche',
  EPARGNE_SALARIALE: 'simulators.tooltips.pee',
  PEE_PERCOL: 'simulators.tooltips.pee',
  PER_INDIVIDUEL: 'simulators.tooltips.perIn',
  PER_MADELIN: 'simulators.tooltips.perMadelin',
  HOME_OFFICE: 'simulators.tooltips.homeUtils',
  MADELIN: 'simulators.tooltips.madelin',
  VPLR: 'simulators.tooltips.vplrQuarters',
  IP_BOX: 'simulators.tooltips.ipBox',
  SCPI_USUFRUIT: 'simulators.tooltips.usufruit',
  ART: 'simulators.tooltips.art',
  MECENAT: 'simulators.tooltips.mecenat',
  CIR: 'simulators.tooltips.cir',
  CII: 'simulators.tooltips.cii',
  TRADEMARK: 'simulators.tooltips.trademarkRate',
  GIRARDIN: 'simulators.tooltips.girardin',
  DONS: 'simulators.tooltips.donsPersonal'
};

/** Maps a backend optimization lever/delta code to its detailed i18n tooltip key. */
export function resolveLeverTooltipKey(code: string): string {
  return LEVER_TOOLTIP_KEYS[code] ?? 'simulators.tooltips.salaryShare';
}
