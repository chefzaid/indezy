import { Page } from '@playwright/test';
import { offer } from '../../e2e/helpers/offer-feed';
import { emptyDashboardStats, mockWorkspaceSession } from '../../e2e/helpers/workspace';
import { mockWorkspaceData } from '../../e2e/helpers/workspace-data';

/**
 * A demo workspace for the presentation page's screenshots: an invented freelancer, invented ESNs and clients, and
 * offers written for the picture, localized in French and English. No real client, contact or offer.
 */
export async function mockDemoWorkspace(page: Page, language: 'fr' | 'en', theme: 'light' | 'dark'): Promise<void> {
  const fr = language === 'fr';
  await mockWorkspaceSession(page, language);
  await page.addInitScript(([lang, mode]) => {
    localStorage.setItem('indezy-theme', mode);
    localStorage.setItem('indezy_user', JSON.stringify({ id: 1, email: 'camille@demo.example', firstName: 'Camille', lastName: 'Laurent' }));
    localStorage.setItem('indezy-lang', lang);
  }, [language, theme]);
  await mockWorkspaceData(page, language);
  const card = (projectId: number, role: string, status: string, clientName: string, dailyRate: number, techStack: string,
                extra: Record<string, unknown> = {}) => ({ projectId, role, status, clientName, dailyRate, techStack, workMode: 'HYBRID',
    sourceName: 'Free-Work', startDate: '2026-12-01', durationInMonths: 6, totalSteps: 0, completedSteps: 0, failedSteps: 0,
    updatedAt: new Date().toISOString(), ...extra });
  await page.route('**/api/projects/kanban/1*', route => route.fulfill({ json: { inactivityDays: 14,
    columnOrder: ['CONTACT', 'INTERVIEW', 'OFFER', 'LOST', 'WON'], columns: {
      CONTACT: [
        card(1, fr ? 'Lead développeur Java' : 'Senior Java Tech Lead', 'CONTACT', 'Nova Conseil', 680, 'Java, Spring Boot, Kafka'),
        card(2, 'DevOps AWS', 'CONTACT', 'Atlas Digital', 620, 'AWS, Terraform, Kubernetes', { workMode: 'REMOTE' }),
        card(3, fr ? 'Développeur Angular' : 'Angular Developer', 'CONTACT', 'Héliade', 560, 'Angular, TypeScript')
      ],
      INTERVIEW: [
        card(4, fr ? 'Architecte cloud' : 'Cloud Architect', 'INTERVIEW', fr ? 'Banque Méridienne' : 'Meridian Bank', 780, 'Azure, Kubernetes',
          { totalSteps: 3, completedSteps: 2 }),
        card(5, 'Tech lead Node.js', 'INTERVIEW', 'Orion Services', 700, 'Node.js, PostgreSQL', { totalSteps: 2, completedSteps: 1 })
      ],
      OFFER: [
        card(6, 'Data engineer', 'OFFER', fr ? 'Énergie Verte' : 'GreenGrid Energy', 650, 'Python, Spark, Airflow',
          { totalSteps: 3, completedSteps: 3 })
      ],
      LOST: [
        card(8, fr ? 'Développeur Python' : 'Python Developer', 'LOST', 'Studio Pixel', 480, 'Python, Django',
          { refusedBy: 'FREELANCE', lostReason: 'RATE_TOO_LOW' }),
        card(9, fr ? 'Développeur Go' : 'Go Developer', 'LOST', 'Fintech Halo', 600, 'Go, gRPC',
          { refusedBy: 'RECRUITER', lostReason: 'POSITION_FILLED' })
      ],
      WON: [
        card(7, 'Lead Java Kafka', 'WON', fr ? 'Assurances du Lac' : 'Lakeview Insurance', 720, 'Java, Kafka',
          { totalSteps: 3, completedSteps: 3 })
      ]
    } } }));
  const day = (offset: number) => new Date(Date.now() - offset * 3600 * 1000).toISOString();
  const offers = [
    offer(1, { title: fr ? 'Développeur Java Spring Boot senior' : 'Senior Java Spring Boot Developer', company: 'Nova Conseil',
      summary: fr ? 'Refonte d’un SI bancaire en Java 25 et Spring Boot avec architecture événementielle Kafka.'
        : 'Modernizing a core banking platform in Java 25 and Spring Boot with Kafka event streaming.',
      rateMin: 600, rateMax: 700, city: 'Paris', departmentCode: '75', departmentName: 'Paris', publishedAt: day(2),
      match: { score: 92, skills: ['Java', 'Spring Boot', 'Kafka'], rate: 'MEETS', place: 'NEAR' } }),
    offer(2, { title: fr ? 'Architecte Kubernetes / AWS' : 'Kubernetes / AWS Architect', company: 'Atlas Digital',
      summary: fr ? 'Conception d’une plateforme multi-cluster EKS, Terraform et GitOps en télétravail complet.'
        : 'Designing a multi-cluster EKS, Terraform, and GitOps platform for a fully remote engineering team.',
      siteName: 'Collective.work', site: 'COLLECTIVE', rateMin: 750, rateMax: 850, workMode: 'REMOTE', remoteDaysPerWeek: 5,
      city: null, skills: ['Kubernetes', 'AWS', 'Terraform'], publishedAt: day(5) }),
    offer(3, { title: fr ? 'Tech lead Angular' : 'Angular Tech Lead', company: 'Héliade', siteName: 'Cherry Pick', site: 'CHERRY_PICK',
      summary: fr ? 'Encadrement technique d’une équipe front-end Angular 22 / TypeScript sur un portail B2B.'
        : 'Leading an Angular 22 / TypeScript frontend squad building a B2B customer portal.',
      rateMin: 620, rateMax: 680, city: 'Lyon', departmentCode: '69', departmentName: 'Rhône',
      skills: ['Angular', 'TypeScript', 'RxJS'], publishedAt: day(9) }),
    offer(4, { title: fr ? 'Data engineer Python / Spark' : 'Python / Spark Data Engineer',
      company: fr ? 'Énergie Verte' : 'GreenGrid Energy', siteName: 'LeHibou', site: 'LEHIBOU', rateMin: 580, rateMax: 650,
      summary: fr ? 'Pipelines temps réel et lakehouse Spark / Airflow pour la prévision énergétique.'
        : 'Building real-time Spark and Airflow lakehouse pipelines for energy forecasting.',
      city: 'Nantes', departmentCode: '44', departmentName: 'Loire-Atlantique', skills: ['Python', 'Spark', 'Airflow'], publishedAt: day(20) }),
    offer(5, { title: fr ? 'Développeur Go backend' : 'Backend Go Developer', company: 'Orion Services', siteName: 'Free-Work',
      summary: fr ? 'Services haute performance en Go, gRPC et PostgreSQL pour une plateforme de paiement.'
        : 'High-throughput Go, gRPC, and PostgreSQL microservices for a payment platform.',
      rateMin: 600, rateMax: 650, city: 'Lille', departmentCode: '59', departmentName: 'Nord',
      skills: ['Go', 'gRPC', 'PostgreSQL'], publishedAt: day(30) })
  ];
  const site = (code: string, name: string, openOffers: number) => ({ site: code, name, homeUrl: 'https://example.org', openOffers,
    lastSuccessAt: new Date().toISOString(), failing: false });
  const sites = [
    site('FREE_WORK', 'Free-Work', 812), site('COLLECTIVE', 'Collective.work', 430), site('CHERRY_PICK', 'Cherry Pick', 142),
    site('LEHIBOU', 'LeHibou', 118), site('COMET', 'Comet', 94), site('BOAMP', 'BOAMP', 210),
    site('WORKDISPO', 'WorkDispo', 64), site('FREELANCE_INFORMATIQUE', 'Freelance-Informatique', 186),
    site('SILKHOM', 'Silkhom', 52), site('CRÈME_DE_LA_CRÈME', 'Crème de la Crème', 44),
    site('MALT', 'Malt', 120), site('JEAN_MICHEL', 'Jean-Michel.io', 38),
    site('KICKLOX', 'Kicklox', 34), site('TALENT_IO', 'Talent.io', 29), site('WELCOME_TO_THE_JUNGLE', 'Welcome to the Jungle', 76),
    site('HELLO_WORK', 'HelloWork', 61), site('APEC', 'APEC', 88), site('FRANCE_TRAVAIL', 'France Travail', 95),
    site('CHOOSE_YOUR_BOSS', 'ChooseYourBoss', 41), site('LES_JEUDIS', 'LesJeudis', 33),
    site('FREELANCE_REPUBLIK', 'FreelanceRepublik', 47), site('CLUB_FREELANCE', 'ClubFreelance', 58),
    site('TURNK', 'TurnK', 22), site('TWENTY_SEVEN', '27', 19), site('INSITO', 'Insitoo', 46),
    site('INDE_PRO', 'IndéPro', 27), site('PLACE_DES_MARCHES', 'PLACE', 36), site('TED', 'TED Europa', 42)
  ];
  await page.route('**/api/offers/sites?*', route => route.fulfill({ json: sites }));
  await page.route('**/api/offers/sites', route => route.fulfill({ json: sites }));
  await page.route('**/api/offers/sites/health*', route => route.fulfill({ json: { sites, leftOut: [], refreshEnabled: true } }));
  await page.route('**/api/offers?*', route => route.fulfill({ json: { content: offers, page: 0, size: 20, totalElements: 3169, totalPages: 159,
    distanceAvailable: true, matchAvailable: true } }));
  await page.route('**/api/offers', route => route.fulfill({ json: { content: offers, page: 0, size: 20, totalElements: 3169, totalPages: 159,
    distanceAvailable: true, matchAvailable: true } }));
  await page.route('**/api/offers/searches/suggestions', route => route.fulfill({ json: { suggestions: [], missing: [] } }));
  await page.route('**/api/ai/settings', route => route.fulfill({ json: { enabled: true, hasApiKey: false, quotaRemaining: 40 } }));
  await page.route('**/api/quotes*', route => route.fulfill({ json: [] }));
  await page.route('**/api/expenses*', route => route.fulfill({ json: [] }));
  await page.route('**/api/compliance*', route => route.fulfill({ json: [] }));
  const soon = (days: number, hour: number) => {
    const date = new Date();
    date.setDate(date.getDate() + days);
    date.setHours(hour, 0, 0, 0);
    return date.toISOString().slice(0, 19);
  };
  await page.route('**/api/projects/stats/dashboard/1*', route => route.fulfill({ json: { ...emptyDashboardStats,
    targetDailyRate: 680, averageObtainedDailyRate: 705, totalProjects: 24, activeProjects: 6, wonProjects: 5, lostProjects: 7,
    averageDailyRate: 662, totalEstimatedRevenue: 158400, forecastRevenue: 61200,
    projectsByStatus: { CONTACT: 3, INTERVIEW: 2, OFFER: 1, WON: 5, LOST: 7 }, projectsByWorkMode: { HYBRID: 12, REMOTE: 8, ONSITE: 4 },
    upcomingInterviews: [
      { stepId: 1, projectId: 4, title: fr ? 'Entretien technique' : 'Technical interview', date: soon(1, 10),
        role: fr ? 'Architecte cloud' : 'Cloud Architect', clientName: fr ? 'Banque Méridienne' : 'Meridian Bank' },
      { stepId: 2, projectId: 5, title: fr ? 'Rencontre client' : 'Client meeting', date: soon(3, 14),
        role: 'Tech lead Node.js', clientName: 'Orion Services' }],
    followUpsDue: [{ contactId: 3, name: 'Julie Moreau', clientName: 'Nova Conseil', daysWaiting: 6, channel: 'EMAIL' }],
    trends: [{ metric: 'OPPORTUNITIES', current: 14, previous: 9 }, { metric: 'INTERVIEWS', current: 7, previous: 4 },
      { metric: 'WON', current: 2, previous: 1 }, { metric: 'DAILY_RATE', current: 705, previous: 650 }],
    sourceRoi: [{ sourceName: 'Free-Work', totalProjects: 9, wonProjects: 2, conversionRate: 22 },
      { sourceName: fr ? 'Réseau' : 'Network', totalProjects: 6, wonProjects: 2, conversionRate: 33 },
      { sourceName: 'LeHibou', totalProjects: 5, wonProjects: 1, conversionRate: 20 }],
    dailyRateEvolution: [{ period: '2026-Q1', averageAskedRate: 640, averageObtainedRate: 620, projectCount: 5 },
      { period: '2026-Q2', averageAskedRate: 660, averageObtainedRate: 650, projectCount: 6 },
      { period: '2026-Q3', averageAskedRate: 690, averageObtainedRate: 680, projectCount: 7 },
      { period: '2026-Q4', averageAskedRate: 720, averageObtainedRate: 705, projectCount: 6 }],
    conversionFunnel: [], funnelBySource: [], funnelByClientType: [], funnelByEsn: [], missionsEndingSoon: [], staleOpportunities: [],
    upcomingRenewals: [], onThisDay: [], dormantContacts: [], skillTrends: [], processDurations: [], activityHeatmap: [], lostReasonsBreakdown: {} } }));
  await page.route('**/api/users/profile', route => route.fulfill({ json: { id: 1, firstName: 'Camille', lastName: 'Laurent',
    email: 'camille@demo.example', skills: ['Java', 'Spring Boot', 'Kafka'], targetDailyRate: 680, city: 'Paris' } }));
  await page.route('**/api/users/preferences', route => route.fulfill({ json: { theme, language, inactivityDays: 14, followUpDays: 5 } }));
}

/** An activity report waiting for its client's approval, as the validation link shows it. */
export async function mockDemoReport(page: Page, language: 'fr' | 'en', theme: 'light' | 'dark'): Promise<void> {
  const fr = language === 'fr';
  await page.addInitScript(([lang, mode]) => {
    localStorage.setItem('indezy-lang', lang);
    localStorage.setItem('indezy-theme', mode);
  }, [language, theme]);
  const days = [];
  for (let date = new Date(2026, 10, 2); date.getMonth() === 10; date.setDate(date.getDate() + 1)) {
    const weekday = date.getDay();
    const iso = `2026-11-${String(date.getDate()).padStart(2, '0')}`;
    if (weekday !== 0 && weekday !== 6 && iso !== '2026-11-11') {
      days.push({ date: iso, type: weekday === 3 || weekday === 5 ? 'REMOTE' : 'ONSITE', halfDay: iso === '2026-11-20' });
    }
  }
  const sum = (filter: (d: { type: string; halfDay: boolean }) => boolean) => days.filter(filter).reduce((t, d) => t + (d.halfDay ? 0.5 : 1), 0);
  await page.route('**/api/public/activity-reports', route => route.fulfill({ json: {
    consultantName: 'Camille Laurent', clientName: fr ? 'Assurances du Lac' : 'Lakeview Insurance', middlemanName: 'Nova Conseil',
    missionRole: 'Lead Java Kafka', showsLocation: true, report: { projectId: 7, year: 2026, month: 11, status: 'SUBMITTED', days,
      publicHolidays: [{ date: '2026-11-01', holiday: 'ALL_SAINTS' }, { date: '2026-11-11', holiday: 'ARMISTICE' }], businessDays: 20,
      workedDays: sum(() => true), onsiteDays: sum(d => d.type === 'ONSITE'), remoteDays: sum(d => d.type === 'REMOTE'), absenceDays: 0,
      dailyRate: 720, amount: sum(() => true) * 720, missionStart: '2026-09-01', missionEnd: '2027-02-28' } } }));
}
