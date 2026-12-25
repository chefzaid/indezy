import { ProjectDto, ProjectStatus } from '../../models';
import { CommuteInfoDto } from '../../models/commute.models';
import { SkillNames } from '../../shared/utils/skill-names';
import { countActiveFilters, filterProjects, getProjectStatus, missionLastDay, sortProjects } from './project-filter.util';

const project = (overrides: Partial<ProjectDto>): ProjectDto => ({ role: 'Dev', dailyRate: 600, ...overrides });

describe('project filters', () => {
  const projects = [
    project({ id: 1, status: ProjectStatus.WON, startDate: '2026-01-01', durationInMonths: 6 }),
    project({ id: 2, status: ProjectStatus.LOST, startDate: '2026-03-01', durationInMonths: 12 }),
    project({ id: 3, status: ProjectStatus.WON })
  ];

  it('filters by pipeline status', () => {
    expect(filterProjects(projects, { status: 'WON' }).map(p => p.id)).toEqual([1, 3]);
  });

  it('filters by season, including opportunities outside any season', () => {
    const seasonal = [
      project({ id: 4, seasonId: 1 }),
      project({ id: 5, seasonId: 2 }),
      project({ id: 6 })
    ];
    expect(filterProjects(seasonal, { season: 1 }).map(p => p.id)).toEqual([4]);
    expect(filterProjects(seasonal, { season: '2' }).map(p => p.id)).toEqual([5]);
    expect(filterProjects(seasonal, { season: 'none' }).map(p => p.id)).toEqual([6]);
    expect(filterProjects(seasonal, { season: '' }).map(p => p.id)).toEqual([4, 5, 6]);
  });

  it('keeps the opportunities in the pipeline, the archived ones or both, counting the filter when set', () => {
    const shelved = [project({ id: 7 }), project({ id: 8, archivedAt: '2026-10-01T03:30:00' })];
    expect(filterProjects(shelved, { archived: 'active' }).map(p => p.id)).toEqual([7]);
    expect(filterProjects(shelved, { archived: 'archived' }).map(p => p.id)).toEqual([8]);
    expect(filterProjects(shelved, { archived: '' }).map(p => p.id)).toEqual([7, 8]);
    expect(countActiveFilters({ archived: 'archived' })).toBe(1);
  });

  it('filters by derived end date and drops projects without one', () => {
    const result = filterProjects(projects, { endDateFrom: '2026-08-01' });
    expect(result.map(p => p.id)).toEqual([2]);
  });

  it('compares calendar days, a picked day or one typed in the address, both ends included', () => {
    // A picked day is local midnight; the mission's start is read as its day, not as UTC midnight (01:00 in Paris).
    expect(filterProjects(projects, { startDateTo: new Date(2026, 0, 1) }).map(p => p.id)).toEqual([1]);
    expect(filterProjects(projects, { startDateFrom: '2026-01-01', startDateTo: '2026-01-01' }).map(p => p.id)).toEqual([1]);
    expect(filterProjects(projects, { startDateFrom: new Date(2026, 0, 2) }).map(p => p.id)).toEqual([2]);
    // The end filters read the mission's last day: 30 June for six months from 1 January.
    expect(filterProjects(projects, { endDateFrom: new Date(2026, 5, 30), endDateTo: '2026-06-30' }).map(p => p.id)).toEqual([1]);
    expect(filterProjects(projects, { endDateTo: new Date(2026, 5, 29) }).map(p => p.id)).toEqual([]);
  });

  it('gives a mission\'s last day as the server does, at a shorter month\'s end and when ended early', () => {
    expect(missionLastDay({ startDate: '2026-01-01', durationInMonths: 3 })).toBe('2026-03-31');
    // From 31 January, a month ends on 27 February (28 less a day), not past it in March.
    expect(missionLastDay({ startDate: '2026-01-31', durationInMonths: 1 })).toBe('2026-02-27');
    expect(missionLastDay({ startDate: '2026-08-31', durationInMonths: 6 })).toBe('2027-02-27');
    expect(missionLastDay({ startDate: '2027-11-30', durationInMonths: 3 })).toBe('2028-02-28');
    expect(missionLastDay({ startDate: '2026-01-01', durationInMonths: 6, endedOn: '2026-02-15' })).toBe('2026-02-15');
    expect(missionLastDay({ startDate: '2026-01-01' })).toBeUndefined();
  });

  it('counts only filters that are applied', () => {
    expect(countActiveFilters({ status: 'WON', searchQuery: ' ', client: 'Acme' })).toBe(2);
  });

  it('counts a chosen season, or opportunities outside any season, but not every season', () => {
    expect(countActiveFilters({ season: '' })).toBe(0);
    expect(countActiveFilters({ season: 'none' })).toBe(1);
    expect(countActiveFilters({ season: 4, status: 'WON' })).toBe(2);
  });

  it('combines search, rate, work mode, skills and client filters', () => {
    const opportunities = [
      project({ id: 1, role: 'Java Developer', clientName: 'Acme', workMode: 'REMOTE', techStack: 'Java, Spring' }),
      project({ id: 2, role: 'Java Developer', clientName: 'Acme', workMode: 'ONSITE', techStack: 'Java' }),
      project({ id: 3, role: 'Designer', clientName: 'Studio', workMode: 'REMOTE', techStack: 'Figma', dailyRate: 450 })
    ];
    expect(filterProjects(opportunities, {
      searchQuery: 'JAVA', minRate: '550', maxRate: 650, workMode: 'REMOTE',
      techStack: 'spring', selectedTechStack: ['Spring'], client: 'acme'
    }).map(p => p.id)).toEqual([1]);
    expect(filterProjects(opportunities, { minRate: 550 }).map(p => p.id)).toEqual([1, 2]);
    expect(filterProjects(opportunities, { maxRate: '500' }).map(p => p.id)).toEqual([3]);
    expect(filterProjects(opportunities, { techStack: 'figma' }).map(p => p.id)).toEqual([3]);
    expect(filterProjects(opportunities, { selectedTechStack: ['java', 'Angular'] }).map(p => p.id)).toEqual([1, 2]);
    expect(filterProjects(opportunities, { client: 'studio' }).map(p => p.id)).toEqual([3]);
    expect(filterProjects([project({})], { selectedTechStack: ['Java'], client: 'Acme' })).toEqual([]);
    expect(filterProjects([project({})], { client: 'Acme' })).toEqual([]);

    const extended = [
      project({ id: 10, middlemanName: 'Capgemini', sourceName: 'Free-Work', workAddress: 'La Défense', notes: 'Urgent renewal' })
    ];
    expect(filterProjects(extended, { searchQuery: 'capgemini' }).map(p => p.id)).toEqual([10]);
    expect(filterProjects(extended, { searchQuery: 'free-work' }).map(p => p.id)).toEqual([10]);
    expect(filterProjects(extended, { searchQuery: 'défense' }).map(p => p.id)).toEqual([10]);
    expect(filterProjects(extended, { searchQuery: 'renewal' }).map(p => p.id)).toEqual([10]);
  });

  it('includes date boundaries, rejects missing values on active filters, and matches skill aliases', () => {
    expect(filterProjects(projects, { startDateFrom: '2026-02-01' }).map(p => p.id)).toEqual([2]);
    expect(filterProjects(projects, { startDateTo: '2026-01-01' }).map(p => p.id)).toEqual([1]);
    expect(filterProjects(projects, { endDateTo: '2026-07-01' }).map(p => p.id)).toEqual([1]);
    expect(filterProjects(projects, { duration: '3-6' }).map(p => p.id)).toEqual([1]);
    expect(filterProjects(projects, { duration: '12+' }).map(p => p.id)).toEqual([2]);
    expect(filterProjects(projects, { duration: 'unrecognized' })).toEqual(projects);

    const missingRate = [project({ id: 1, dailyRate: undefined }), project({ id: 2, dailyRate: 600 })];
    expect(filterProjects(missingRate, { minRate: 500 }).map(p => p.id)).toEqual([2]);
    expect(filterProjects(missingRate, { maxRate: 700 }).map(p => p.id)).toEqual([2]);

    const skills = new SkillNames({ JavaScript: ['JS'], 'Spring Boot': ['SpringBoot', 'spring-boot'] });
    const stackItems = [
      project({ id: 1, techStack: 'JS, spring-boot' }),
      project({ id: 2, techStack: undefined })
    ];
    expect(filterProjects(stackItems, { techStack: 'JavaScript' }, skills).map(p => p.id)).toEqual([1]);
    expect(filterProjects(stackItems, { selectedTechStack: ['Spring Boot'] }, skills).map(p => p.id)).toEqual([1]);
  });

  it('distinguishes upcoming, active, finished and undated missions', () => {
    const now = new Date('2026-04-01');
    expect(getProjectStatus(project({ startDate: '2026-05-01' }), now)).toBe('upcoming');
    expect(getProjectStatus(projects[0], now)).toBe('inProgress');
    expect(getProjectStatus(projects[0], new Date('2027-01-01'))).toBe('completed');
    expect(getProjectStatus(projects[2], now)).toBe('unknown');
    expect(getProjectStatus(project({ startDate: '2026-01-01' }), now)).toBe('unknown');
    // On its last day it is still in progress; ended from its page, it is completed before its planned end.
    expect(getProjectStatus(projects[0], new Date(2026, 5, 30, 18))).toBe('inProgress');
    expect(getProjectStatus(projects[0], new Date(2026, 6, 1, 8))).toBe('completed');
    expect(getProjectStatus(project({ startDate: '2026-01-01', durationInMonths: 6, endedOn: '2026-03-01' }), now)).toBe('completed');
  });

  it('sorts rates numerically and text without case differences in either direction', () => {
    const opportunities = [
      project({ id: 1, role: 'Zebra', clientName: 'Acme', dailyRate: 600, startDate: '2026-02-01' }),
      project({ id: 2, role: 'alpha', clientName: 'Beta', dailyRate: 1000, startDate: '2026-01-01' }),
      project({ id: 3, role: '', dailyRate: undefined })
    ];
    expect(sortProjects([...opportunities], 'dailyRate', 'asc').map(p => p.id)).toEqual([1, 2, 3]);
    expect(sortProjects([...opportunities], 'dailyRate', 'desc').map(p => p.id)).toEqual([2, 1, 3]);
    expect(sortProjects([...opportunities], 'role', 'asc').map(p => p.id)).toEqual([3, 2, 1]);
    expect(sortProjects([...opportunities], 'clientName', 'desc').map(p => p.id)).toEqual([2, 1, 3]);
    expect(sortProjects([...opportunities], 'startDate', 'asc').map(p => p.id)).toEqual([2, 1, 3]);
    expect(sortProjects([...opportunities], 'unknown', 'asc')).toEqual(opportunities);
    expect(sortProjects(projects.slice(0, 2), 'dailyRate', 'asc')).toEqual(projects.slice(0, 2));
  });

  it('sorts known commute durations before missing estimates', () => {
    const commutes = new Map<number, CommuteInfoDto>([
      [1, { durationInSeconds: 900, monthlySeconds: 36000 } as CommuteInfoDto],
      [2, { durationInSeconds: 3600, monthlySeconds: 28800 } as CommuteInfoDto]
    ]);
    expect(sortProjects([...projects], 'commuteTime', 'asc', commutes).map(p => p.id)).toEqual([2, 1, 3]);
    expect(sortProjects([...projects], 'commuteTime', 'desc', commutes).map(p => p.id)).toEqual([3, 1, 2]);
    expect(sortProjects([...projects], 'commuteTime', 'asc')).toEqual(projects);
    expect(sortProjects([project({}), project({})], 'commuteTime', 'asc')).toHaveSize(2);
  });

  it('filters by source, pricing kind, middleman, favorite, lost reason, and missing duration, and sorts by fixedBudget and totalRevenue', () => {
    const rich = [
      project({
        id: 1, role: 'Regie', sourceId: 10, pricingKind: 'REGIE', dailyRate: 700,
        middlemanName: 'Sfeir', isFavorite: true, totalRevenue: 140_000, durationInMonths: 6
      }),
      project({
        id: 2, role: 'Forfait', sourceId: 20, pricingKind: 'FORFAIT', dailyRate: 0, fixedBudget: 25_000,
        totalRevenue: 25_000, lostReason: 'RATE_TOO_LOW', durationInMonths: undefined
      }),
      project({
        id: 3, role: 'Forfait Big', sourceId: 10, pricingKind: 'FORFAIT', dailyRate: 600, fixedBudget: 80_000,
        totalRevenue: 80_000, isFavorite: false, durationInMonths: 3
      }),
      project({
        id: 4, role: 'Default Regie', sourceId: undefined, pricingKind: undefined, dailyRate: 0, fixedBudget: 0,
        totalRevenue: 0, middlemanName: undefined
      })
    ];

    expect(filterProjects(rich, { source: 10 }).map(p => p.id)).toEqual([1, 3]);
    expect(filterProjects(rich, { source: '20' }).map(p => p.id)).toEqual([2]);
    expect(filterProjects(rich, { pricingKind: 'FORFAIT' }).map(p => p.id)).toEqual([2, 3]);
    expect(filterProjects(rich, { pricingKind: 'REGIE' }).map(p => p.id)).toEqual([1, 4]);
    expect(filterProjects(rich, { middleman: ' SFEIR ' }).map(p => p.id)).toEqual([1]);
    expect(filterProjects(rich, { isFavorite: true }).map(p => p.id)).toEqual([1]);
    expect(filterProjects(rich, { lostReason: 'RATE_TOO_LOW' }).map(p => p.id)).toEqual([2]);
    expect(filterProjects(rich, { duration: '1-3' }).map(p => p.id)).toEqual([3]);

    expect(countActiveFilters({
      selectedTechStack: ['Java'], source: 10, pricingKind: 'FORFAIT',
      middleman: 'Sfeir', isFavorite: true, lostReason: 'RATE_TOO_LOW'
    })).toBe(6);

    // fixedBudget sorts FORFAIT with positive budget first, others last
    expect(sortProjects([...rich], 'fixedBudget', 'asc').map(p => p.id).slice(0, 2)).toEqual([2, 3]);
    expect(sortProjects([...rich], 'fixedBudget', 'desc').map(p => p.id).slice(0, 2)).toEqual([3, 2]);
    // dailyRate skips FORFAIT and <= 0 rates
    expect(sortProjects([...rich], 'dailyRate', 'asc').map(p => p.id)[0]).toBe(1);
    // totalRevenue sorts positive revenues ahead of 0/missing
    expect(sortProjects([...rich], 'totalRevenue', 'desc').map(p => p.id)).toEqual([1, 3, 2, 4]);
    expect(sortProjects([...rich], 'totalRevenue', 'asc').map(p => p.id)).toEqual([2, 3, 1, 4]);
  });
});
