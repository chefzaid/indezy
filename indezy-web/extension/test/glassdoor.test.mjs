import test from 'node:test';
import assert from 'node:assert/strict';
import { buildGlassdoorImportUrl, isGlassdoorUrl, mergeGlassdoorSnapshots, parseGlassdoorSnapshot } from '../glassdoor.js';

test('recognizes Glassdoor URLs and rejects other domains', () => {
  assert.equal(isGlassdoorUrl('https://www.glassdoor.fr/Avis/Capgemini-Avis-E3803.htm'), true);
  assert.equal(isGlassdoorUrl('https://glassdoor.com/Overview/Working-at-Acme.htm'), true);
  assert.equal(isGlassdoorUrl('https://www.glassdoor.co.uk/Reviews/Acme.htm'), true);
  assert.equal(isGlassdoorUrl('https://glassdoor.evil.com/Reviews/Acme.htm'), false);
  assert.equal(isGlassdoorUrl('https://example.com/glassdoor.fr'), false);
  assert.equal(isGlassdoorUrl('chrome://extensions'), false);
});

test('extracts French and English Glassdoor summary metrics from visible text', () => {
  const fr = parseGlassdoorSnapshot({
    title: 'Capgemini Avis | Glassdoor',
    text: 'Note globale 3,7 ★ · 4,2k avis · 71 % recommandent à un ami · 82 % approuvent le PDG',
    url: 'https://www.glassdoor.fr/Avis/Capgemini-Avis-E3803.htm'
  });
  assert.deepEqual(fr, {
    source: 'GLASSDOOR',
    companyName: 'Capgemini',
    overallRating: 3.7,
    recommendPercent: 71,
    ceoApprovalPercent: 82,
    reviewCount: 4200,
    sourceUrl: 'https://www.glassdoor.fr/Avis/Capgemini-Avis-E3803.htm'
  });

  const en = parseGlassdoorSnapshot({
    title: 'Acme Corp Reviews | Glassdoor',
    text: 'Overall rating 4.2 / 5 from 350 reviews. Recommend to a friend: 84%. Approve of CEO: 90%.',
    url: 'https://www.glassdoor.com/Reviews/Acme-Reviews-E99.htm'
  });
  assert.equal(en.companyName, 'Acme Corp');
  assert.equal(en.overallRating, 4.2);
  assert.equal(en.reviewCount, 350);
  assert.equal(en.recommendPercent, 84);
  assert.equal(en.ceoApprovalPercent, 90);

  assert.equal(parseGlassdoorSnapshot({ title: 'X', text: 'No rating here', url: 'https://www.glassdoor.fr/Avis/X' }), null);
  assert.equal(parseGlassdoorSnapshot({ title: 'X', text: '4.0 / 5', url: 'https://other.example' }), null);

  const hyphenated = parseGlassdoorSnapshot({
    title: 'T-Systems Reviews | Glassdoor',
    text: 'Overall rating 4.0 / 5 from 120 reviews.',
    url: 'https://www.glassdoor.com/Reviews/T-Systems-Reviews-E1.htm'
  });
  assert.equal(hyphenated.companyName, 'T-Systems');

  const prefixEn = parseGlassdoorSnapshot({
    title: 'Working at Jean-Paul Tech | Glassdoor',
    text: 'Overall rating 4.3 / 5 from 80 reviews.',
    url: 'https://www.glassdoor.com/Overview/Working-at-Jean-Paul-Tech.htm'
  });
  assert.equal(prefixEn.companyName, 'Jean-Paul Tech');

  const prefixFr = parseGlassdoorSnapshot({
    title: 'Travailler chez Capgemini | Glassdoor',
    text: 'Note globale 3,8 ★ · 2k avis',
    url: 'https://www.glassdoor.fr/Pr%C3%A9sentation/Travailler-chez-Capgemini.htm'
  });
  assert.equal(prefixFr.companyName, 'Capgemini');

  const multiline = parseGlassdoorSnapshot({
    title: 'Working at Capgemini - Paris | Glassdoor',
    text: 'Overall rating 4.2 / 5\n120 reviews',
    url: 'https://www.glassdoor.com/Overview/Working-at-Capgemini.htm'
  });
  assert.equal(multiline.companyName, 'Capgemini');
  assert.equal(multiline.reviewCount, 120);

  const sameLineRatingAndCount = parseGlassdoorSnapshot({
    title: 'Acme Reviews | Glassdoor',
    text: 'Overall rating 4.2 250 reviews · 80% recommend to a friend',
    url: 'https://www.glassdoor.com/Reviews/Acme-Reviews-E12.htm'
  });
  assert.equal(sameLineRatingAndCount.overallRating, 4.2);
  assert.equal(sameLineRatingAndCount.reviewCount, 250);

  const groupedCount = parseGlassdoorSnapshot({
    title: 'BigCo Avis | Glassdoor',
    text: 'Note globale 3,9 ★ · 12\u202f500 avis',
    url: 'https://www.glassdoor.fr/Avis/BigCo-Avis-E13.htm'
  });
  assert.equal(groupedCount.overallRating, 3.9);
  assert.equal(groupedCount.reviewCount, 12500);

  const frPrefixNoSur = parseGlassdoorSnapshot({
    title: 'Avis Capgemini | Glassdoor',
    text: 'Note globale 3,8 ★ · 450 avis',
    url: 'https://www.glassdoor.fr/Avis/Capgemini-Avis-E3803.htm'
  });
  assert.equal(frPrefixNoSur.companyName, 'Capgemini');

  const frColonSuffix = parseGlassdoorSnapshot({
    title: 'Capgemini : avis des employés | Glassdoor',
    text: 'Note globale 3,8 ★ · 450 avis',
    url: 'https://www.glassdoor.fr/Avis/Capgemini-Avis-E3803.htm'
  });
  assert.equal(frColonSuffix.companyName, 'Capgemini');

  const frEmployeesChez = parseGlassdoorSnapshot({
    title: "Avis d'employés chez Capgemini | Glassdoor",
    text: 'Note globale 3,9 ★ · 500 avis · Approbation de la PDG : 79 %',
    url: 'https://www.glassdoor.fr/Avis/Capgemini-Avis-E3803.htm'
  });
  assert.equal(frEmployeesChez.companyName, 'Capgemini');
  assert.equal(frEmployeesChez.ceoApprovalPercent, 79);

  const frSalariesChez = parseGlassdoorSnapshot({
    title: 'Avis de salariés chez Sopra Steria | Glassdoor',
    text: 'Note globale 3,6 ★ · 1 200 avis',
    url: 'https://www.glassdoor.fr/Avis/Sopra-Steria-Avis-E99.htm'
  });
  assert.equal(frSalariesChez.companyName, 'Sopra Steria');

  const frPresentation = parseGlassdoorSnapshot({
    title: 'Présentation de Capgemini | Glassdoor',
    text: 'Note globale 4 · 1,2 M avis · 71 % recommanderaient à un ami · Approuve la PDG : 84 %',
    url: 'https://www.glassdoor.fr/Pr%C3%A9sentation/Capgemini.htm'
  });
  assert.equal(frPresentation.companyName, 'Capgemini');
  assert.equal(frPresentation.overallRating, 4);
  assert.equal(frPresentation.reviewCount, 1_200_000);
  assert.equal(frPresentation.recommendPercent, 71);
  assert.equal(frPresentation.ceoApprovalPercent, 84);

  const frSalairesColon = parseGlassdoorSnapshot({
    title: 'Capgemini : salaires, avis, avantages | Glassdoor',
    text: '5 ★ · 1.5M reviews · Recommandation : 76 % · CEO approval: 88%',
    url: 'https://www.glassdoor.fr/Avis/Capgemini.htm'
  });
  assert.equal(frSalairesColon.companyName, 'Capgemini');
  assert.equal(frSalairesColon.overallRating, 5);
  assert.equal(frSalairesColon.reviewCount, 1_500_000);
  assert.equal(frSalairesColon.recommendPercent, 76);
  assert.equal(frSalairesColon.ceoApprovalPercent, 88);

  const frSurAndTwoDecimals = parseGlassdoorSnapshot({
    title: "Avis de salariés sur Capgemini | Glassdoor",
    text: '4,25 sur 5 · 78 % des employés recommanderaient · 320 avis',
    url: 'https://www.glassdoor.fr/Avis/Capgemini.htm'
  });
  assert.equal(frSurAndTwoDecimals.companyName, 'Capgemini');
  assert.equal(frSurAndTwoDecimals.overallRating, 4.3);
  assert.equal(frSurAndTwoDecimals.recommendPercent, 78);

  const frEntreprisePrefix = parseGlassdoorSnapshot({
    title: "Avis sur l'entreprise Doctolib | Glassdoor",
    text: '3.75 out of 5 · 82% of employees would recommend · 900 reviews',
    url: 'https://www.glassdoor.fr/Avis/Doctolib.htm'
  });
  assert.equal(frEntreprisePrefix.companyName, 'Doctolib');
  assert.equal(frEntreprisePrefix.overallRating, 3.8);
  assert.equal(frEntreprisePrefix.recommendPercent, 82);

  const enOverviewSuffix = parseGlassdoorSnapshot({
    title: 'Datadog Overview | Glassdoor',
    text: 'Overall rating 4.15 · 640 reviews',
    url: 'https://www.glassdoor.com/Overview/Datadog.htm'
  });
  assert.equal(enOverviewSuffix.companyName, 'Datadog');
  assert.equal(enOverviewSuffix.overallRating, 4.2);

  const frSalairesSuffix = parseGlassdoorSnapshot({
    title: 'Zenika Salaires | Glassdoor',
    text: '4,4 sur 5 · 210 avis',
    url: 'https://www.glassdoor.fr/Salaires/Zenika.htm'
  });
  assert.equal(frSalairesSuffix.companyName, 'Zenika');

  const trailingDashAndCeo = parseGlassdoorSnapshot({
    title: 'Capgemini - Avis | Glassdoor',
    text: '3,9 sur 5 · 79 % des employés approuvent le PDG · 1 review',
    url: 'https://www.glassdoor.fr/Avis/Capgemini.htm'
  });
  assert.equal(trailingDashAndCeo.companyName, 'Capgemini');
  assert.equal(trailingDashAndCeo.ceoApprovalPercent, 79);
  assert.equal(trailingDashAndCeo.reviewCount, 1);

  const salairesChezAndCeoEn = parseGlassdoorSnapshot({
    title: 'Salaires chez Alan | Glassdoor',
    text: '4.5 out of 5 · 82% of employees approve of CEO · 45 reviews',
    url: 'https://www.glassdoor.fr/Salaires/Alan.htm'
  });
  assert.equal(salairesChezAndCeoEn.companyName, 'Alan');
  assert.equal(salairesChezAndCeoEn.ceoApprovalPercent, 82);

  const enInterviews = parseGlassdoorSnapshot({
    title: 'Stripe Interviews | Glassdoor',
    text: 'Overall rating 4.1 · Approbation du DG : 85 % · 120 reviews',
    url: 'https://www.glassdoor.com/Interview/Stripe.htm'
  });
  assert.equal(enInterviews.companyName, 'Stripe');
  assert.equal(enInterviews.ceoApprovalPercent, 85);

  const frDeAndPlusCount = parseGlassdoorSnapshot({
    title: 'Avis de Capgemini | Glassdoor',
    text: "Note globale 3,8 ★ · 500+ avis · 85 % d'approbation du PDG",
    url: 'https://www.glassdoor.fr/Avis/Capgemini.htm'
  });
  assert.equal(frDeAndPlusCount.companyName, 'Capgemini');
  assert.equal(frDeAndPlusCount.reviewCount, 500);
  assert.equal(frDeAndPlusCount.ceoApprovalPercent, 85);

  const frApostrophe = parseGlassdoorSnapshot({
    title: "Avis d'Atos | Glassdoor",
    text: 'Overall rating (120 reviews): 4.2',
    url: 'https://www.glassdoor.fr/Avis/Atos.htm'
  });
  assert.equal(frApostrophe.companyName, 'Atos');
  assert.equal(frApostrophe.overallRating, 4.2);
  assert.equal(frApostrophe.reviewCount, 120);

  const enPlusK = parseGlassdoorSnapshot({
    title: 'Doctolib | Glassdoor',
    text: 'Overall rating 4.0 · 1.2K+ reviews',
    url: 'https://www.glassdoor.com/Overview/Doctolib.htm'
  });
  assert.equal(enPlusK.companyName, 'Doctolib');
  assert.equal(enPlusK.reviewCount, 1200);

  const frEntretiensAndFallback = parseGlassdoorSnapshot({
    title: 'Entretiens chez Octo | Glassdoor',
    text: 'Note globale 4,3 · 10k+ avis',
    url: 'https://www.glassdoor.fr/Entretiens/Octo.htm'
  });
  assert.equal(frEntretiensAndFallback.companyName, 'Octo');
  assert.equal(frEntretiensAndFallback.reviewCount, 10000);

  const frSalairesDe = parseGlassdoorSnapshot({
    title: 'Salaires de Capgemini | Glassdoor',
    text: 'Note globale 3,8 · Recommande à un ami : 78 % · 1.4K employee reviews',
    url: 'https://www.glassdoor.fr/Salaires/Capgemini.htm'
  });
  assert.equal(frSalairesDe.companyName, 'Capgemini');
  assert.equal(frSalairesDe.recommendPercent, 78);
  assert.equal(frSalairesDe.reviewCount, 1400);

  const frEntretiensD = parseGlassdoorSnapshot({
    title: "Entretiens d'Alten | Glassdoor",
    text: 'Overall rating 3.6 · 850 total reviews',
    url: 'https://www.glassdoor.fr/Entretiens/Alten.htm'
  });
  assert.equal(frEntretiensD.companyName, 'Alten');
  assert.equal(frEntretiensD.reviewCount, 850);

  const enOverviewAndEnDash = parseGlassdoorSnapshot({
    title: 'Overview of Datadog | Glassdoor',
    text: 'Overall rating 4.2 · 2.1K company reviews',
    url: 'https://www.glassdoor.com/Overview/Datadog.htm'
  });
  assert.equal(enOverviewAndEnDash.companyName, 'Datadog');
  assert.equal(enOverviewAndEnDash.reviewCount, 2100);

  const enDashSuffix = parseGlassdoorSnapshot({
    title: 'Capgemini – Avis | Glassdoor',
    text: 'Note globale 3,7 · 400 avis',
    url: 'https://www.glassdoor.fr/Avis/Capgemini.htm'
  });
  assert.equal(enDashSuffix.companyName, 'Capgemini');

  const frAvisDevoteam = parseGlassdoorSnapshot({
    title: 'Avis Devoteam | Glassdoor',
    text: '4,2 étoiles sur 5 · Avis (1 234)',
    url: 'https://www.glassdoor.fr/Avis/Devoteam.htm'
  });
  assert.equal(frAvisDevoteam.companyName, 'Devoteam');
  assert.equal(frAvisDevoteam.overallRating, 4.2);
  assert.equal(frAvisDevoteam.reviewCount, 1234);

  const frAvisDeloitte = parseGlassdoorSnapshot({
    title: 'Avis Deloitte : 3,8 sur 5 | Glassdoor',
    text: '3.8 stars out of 5 · Reviews (1.2K)',
    url: 'https://www.glassdoor.fr/Avis/Deloitte.htm'
  });
  assert.equal(frAvisDeloitte.companyName, 'Deloitte');
  assert.equal(frAvisDeloitte.overallRating, 3.8);
  assert.equal(frAvisDeloitte.reviewCount, 1200);

  const frAvisDesEmployes = parseGlassdoorSnapshot({
    title: 'Avis des employés chez Capgemini | Glassdoor',
    text: '4.1 ⭐ · 850 avis',
    url: 'https://www.glassdoor.fr/Avis/Capgemini.htm'
  });
  assert.equal(frAvisDesEmployes.companyName, 'Capgemini');
  assert.equal(frAvisDesEmployes.overallRating, 4.1);
  assert.equal(frAvisDesEmployes.reviewCount, 850);

  const enEmployeeReviewsFor = parseGlassdoorSnapshot({
    title: 'Employee Reviews for Acme Corp | Glassdoor',
    text: '4.2 stars · 1,234 Glassdoor reviews',
    url: 'https://www.glassdoor.com/Reviews/Acme-Corp.htm'
  });
  assert.equal(enEmployeeReviewsFor.companyName, 'Acme Corp');
  assert.equal(enEmployeeReviewsFor.overallRating, 4.2);
  assert.equal(enEmployeeReviewsFor.reviewCount, 1234);

  const enSalariesAt = parseGlassdoorSnapshot({
    title: 'Salaries at Capgemini | Glassdoor',
    text: 'Note: 4,2 étoiles · 85 % approuvent le télétravail',
    url: 'https://www.glassdoor.com/Salary/Capgemini.htm'
  });
  assert.equal(enSalariesAt.companyName, 'Capgemini');
  assert.equal(enSalariesAt.overallRating, 4.2);
  assert.equal(enSalariesAt.ceoApprovalPercent, null);

  const frSurLaSociete = parseGlassdoorSnapshot({
    title: 'Avis sur la société Sopra Steria | Glassdoor',
    text: '3,9 étoiles · 500 avis',
    url: 'https://www.glassdoor.fr/Avis/Sopra-Steria.htm'
  });
  assert.equal(frSurLaSociete.companyName, 'Sopra Steria');
  assert.equal(frSurLaSociete.overallRating, 3.9);

  const colonEmployeeReviews = parseGlassdoorSnapshot({
    title: 'Capgemini: Employee Reviews | Glassdoor',
    text: 'Filter by rating: 5 stars (40%)\n4 stars (30%)\n3.9 out of 5 · 1,200 reviews',
    url: 'https://www.glassdoor.com/Reviews/Capgemini.htm'
  });
  assert.equal(colonEmployeeReviews.companyName, 'Capgemini');
  assert.equal(colonEmployeeReviews.overallRating, 3.9);
  assert.equal(colonEmployeeReviews.reviewCount, 1200);

  const colonCompanyOverview = parseGlassdoorSnapshot({
    title: 'Capgemini: Company Overview | Glassdoor',
    text: '5 stars (40%)\n4 stars (30%)\n3.9 out of 5',
    url: 'https://www.glassdoor.com/Overview/Capgemini.htm'
  });
  assert.equal(colonCompanyOverview.companyName, 'Capgemini');
  assert.equal(colonCompanyOverview.overallRating, 3.9);

  const colonCountEn = parseGlassdoorSnapshot({
    title: 'Capgemini: 1,200 Reviews | Glassdoor',
    text: 'Overall rating 4.0 · 1,200 reviews',
    url: 'https://www.glassdoor.com/Reviews/Capgemini.htm'
  });
  assert.equal(colonCountEn.companyName, 'Capgemini');

  const colonCountFr = parseGlassdoorSnapshot({
    title: 'Capgemini : 450 avis | Glassdoor',
    text: 'Note globale 4,1\n82 % de recommandation\nApprobation PDG : 74 %\n450 avis',
    url: 'https://www.glassdoor.fr/Avis/Capgemini.htm'
  });
  assert.equal(colonCountFr.companyName, 'Capgemini');
  assert.equal(colonCountFr.overallRating, 4.1);
  assert.equal(colonCountFr.recommendPercent, 82);
  assert.equal(colonCountFr.ceoApprovalPercent, 74);
  assert.equal(colonCountFr.reviewCount, 450);

  const starHistogramGlyph = parseGlassdoorSnapshot({
    title: 'Capgemini : Présentation',
    text: '5 ★ (42%)\n4 ★ (31%)\n1,200 reviews',
    url: 'https://www.glassdoor.fr/Overview/Capgemini.htm'
  });
  assert.equal(starHistogramGlyph, null);

  const starHistogramUnparen = parseGlassdoorSnapshot({
    title: 'Capgemini : Présentation',
    text: '5 stars 42%\n4 stars 31%\n3.8 out of 5\n1,200 reviews',
    url: 'https://www.glassdoor.fr/Overview/Capgemini.htm'
  });
  assert.equal(starHistogramUnparen.companyName, 'Capgemini');
  assert.equal(starHistogramUnparen.overallRating, 3.8);

  const avisColonPrefix = parseGlassdoorSnapshot({
    title: 'Avis : Capgemini | Glassdoor',
    text: 'Note globale 4,0 · 300 avis',
    url: 'https://www.glassdoor.fr/Avis/Capgemini.htm'
  });
  assert.equal(avisColonPrefix.companyName, 'Capgemini');
  assert.equal(avisColonPrefix.overallRating, 4);

  const merged = mergeGlassdoorSnapshots(
    { source: 'GLASSDOOR', companyName: null, overallRating: 4.1, recommendPercent: null, ceoApprovalPercent: null, reviewCount: null, sourceUrl: 'https://www.glassdoor.com/Overview/Acme.htm' },
    { source: 'GLASSDOOR', companyName: 'Acme', overallRating: 3.9, recommendPercent: 81, ceoApprovalPercent: 88, reviewCount: 540, sourceUrl: 'https://www.glassdoor.com/Overview/Acme.htm' }
  );
  assert.deepEqual(merged, {
    source: 'GLASSDOOR', companyName: 'Acme', overallRating: 4.1, recommendPercent: 81, ceoApprovalPercent: 88, reviewCount: 540,
    sourceUrl: 'https://www.glassdoor.com/Overview/Acme.htm'
  });
});

test('builds an Indezy import URL carrying the captured Glassdoor metrics', () => {
  const url = buildGlassdoorImportUrl('https://indezy.swirlit.dev', {
    companyName: 'Capgemini',
    overallRating: 3.7,
    recommendPercent: 71,
    ceoApprovalPercent: 82,
    reviewCount: 4200,
    sourceUrl: 'https://www.glassdoor.fr/Avis/Capgemini'
  });
  assert.match(url, /^https:\/\/indezy\.swirlit\.dev\/clients\?/);
  assert.match(url, /gdRating=3\.7/);

  const normalized = buildGlassdoorImportUrl('https://indezy.swirlit.dev/', { overallRating: 4.1 });
  assert.equal(normalized, 'https://indezy.swirlit.dev/clients?gdRating=4.1');
  const fallback = buildGlassdoorImportUrl('javascript:alert(1)', { overallRating: 4.1 });
  assert.equal(fallback, 'https://indezy.swirlit.dev/clients?gdRating=4.1');
  assert.match(url, /gdRecommend=71/);
  assert.match(url, /gdCeo=82/);
  assert.match(url, /gdCount=4200/);
});
