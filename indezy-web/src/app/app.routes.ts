import { Routes } from '@angular/router';
import { ownNetworkTab } from './guards/own-network-tab.guard';
import { authGuard } from './guards/auth.guard';
import { projectLinkGuard } from './guards/project-link.guard';
import { onboardingGuard } from './guards/onboarding.guard';
import { adminGuard, featureGuard } from './guards/capability.guards';
import { unsavedChangesGuard } from './shared/guards/unsaved-changes.guard';

export const routes: Routes = [
  {
    // The presentation page, in French at the root and English under /en; an old shared ?project= link opens its mission.
    path: '',
    pathMatch: 'full',
    loadComponent: () => import('./components/home/home.component').then(m => m.HomeComponent),
    canActivate: [projectLinkGuard],
    data: { language: 'fr' }
  },
  {
    path: 'en',
    pathMatch: 'full',
    loadComponent: () => import('./components/home/home.component').then(m => m.HomeComponent),
    data: { language: 'en' }
  },
  {
    path: 'login',
    title: 'auth.login',
    loadComponent: () => import('./components/auth/login/login.component').then(m => m.LoginComponent)
  },
  {
    path: 'register',
    title: 'auth.createAccount',
    loadComponent: () => import('./components/auth/register/register.component').then(m => m.RegisterComponent)
  },
  {
    // The email links of an account signed in with a password.
    path: 'verify-email',
    title: 'auth.verification.title',
    loadComponent: () => import('./components/auth/email-link/verify-email.component').then(m => m.VerifyEmailComponent)
  },
  {
    path: 'forgot-password',
    title: 'auth.reset.forgotTitle',
    loadComponent: () => import('./components/auth/email-link/forgot-password.component').then(m => m.ForgotPasswordComponent)
  },
  {
    path: 'reset-password',
    title: 'auth.reset.title',
    loadComponent: () => import('./components/auth/email-link/reset-password.component').then(m => m.ResetPasswordComponent)
  },
  {
    // Opened by a client contact from a testimonial link, without an account.
    path: 'testimonial',
    title: 'testimonialWriting.pageTitle',
    canDeactivate: [unsavedChangesGuard],
    loadComponent: () => import('./components/testimonial-writing/testimonial-writing.component').then(m => m.TestimonialWritingComponent)
  },
  {
    // Opened by clients and ESNs from an activity report's validation link, without an account.
    path: 'activity-report',
    title: 'activityReports.validation.pageTitle',
    loadComponent: () => import('./components/activity-report-validation/activity-report-validation.component')
      .then(m => m.ActivityReportValidationComponent)
  },
  {
    // Unified Client / ESN Mission Portal opened via a single magic link, without an account.
    path: 'mission-portal/:token',
    title: 'missionPortal.public.pageTitle',
    loadComponent: () => import('./components/mission-portal/mission-portal-page.component')
      .then(m => m.MissionPortalPageComponent)
  },
  {
    // An invitation to the network, opened from its email without an account.
    path: 'network-invitation',
    title: 'networkInvitation.pageTitle',
    loadComponent: () => import('./components/network-invitation/network-invitation.component').then(m => m.NetworkInvitationComponent)
  },
  {
    // The help center and its articles, open with or without an account.
    path: 'help',
    title: 'help.title',
    loadComponent: () => import('./components/help/help-center.component').then(m => m.HelpCenterComponent)
  },
  {
    path: 'help/:slug',
    title: 'help.title',
    loadComponent: () => import('./components/help/help-article.component').then(m => m.HelpArticleComponent)
  },
  {
    // The help center's addresses in each language, as search engines find them (scripts/prerender-help.mjs).
    path: 'aide',
    title: 'help.title',
    loadComponent: () => import('./components/help/help-center.component').then(m => m.HelpCenterComponent),
    data: { language: 'fr' }
  },
  {
    path: 'aide/:slug',
    title: 'help.title',
    loadComponent: () => import('./components/help/help-article.component').then(m => m.HelpArticleComponent),
    data: { language: 'fr' }
  },
  {
    path: 'en/help',
    title: 'help.title',
    loadComponent: () => import('./components/help/help-center.component').then(m => m.HelpCenterComponent),
    data: { language: 'en' }
  },
  {
    path: 'en/help/:slug',
    title: 'help.title',
    loadComponent: () => import('./components/help/help-article.component').then(m => m.HelpArticleComponent),
    data: { language: 'en' }
  },
  {
    // The quarterly market report of the feed's rates, open without an account.
    path: 'market-report',
    title: 'marketReport.title',
    loadComponent: () => import('./components/market-report/market-report.component').then(m => m.MarketReportComponent)
  },
  {
    path: 'calculateur-tjm',
    title: 'publicCalc.tjm.pageTitle',
    loadComponent: () => import('./components/public-tjm-calculator/public-tjm-calculator.component').then(m => m.PublicTjmCalculatorComponent),
    data: { language: 'fr' }
  },
  {
    path: 'en/tjm-calculator',
    title: 'publicCalc.tjm.pageTitle',
    loadComponent: () => import('./components/public-tjm-calculator/public-tjm-calculator.component').then(m => m.PublicTjmCalculatorComponent),
    data: { language: 'en' }
  },
  {
    path: 'verificateur-facturx',
    title: 'publicCalc.facturx.pageTitle',
    loadComponent: () => import('./components/public-facturx-checker/public-facturx-checker.component').then(m => m.PublicFacturXCheckerComponent),
    data: { language: 'fr' }
  },
  {
    path: 'en/facturx-checker',
    title: 'publicCalc.facturx.pageTitle',
    loadComponent: () => import('./components/public-facturx-checker/public-facturx-checker.component').then(m => m.PublicFacturXCheckerComponent),
    data: { language: 'en' }
  },
  {
    // The legal notice, terms of use and privacy policy, open without an account.
    path: 'legal/:document',
    title: 'legal.title',
    loadComponent: () => import('./components/legal/legal-page.component').then(m => m.LegalPageComponent)
  },
  {
    // Visitors without an account write to the Indezy team, answered by email.
    path: 'contact',
    title: 'contact.title',
    canDeactivate: [unsavedChangesGuard],
    loadComponent: () => import('./components/contact/contact-page.component').then(m => m.ContactPageComponent)
  },
  {
    path: 'legal',
    title: 'legal.title',
    pathMatch: 'full',
    redirectTo: 'legal/notice'
  },
  {
    // Opened from a saved search email's unsubscribe link, without an account.
    path: 'emails/unsubscribe',
    title: 'emailsUnsubscribe.title',
    loadComponent: () => import('./components/emails-unsubscribe/emails-unsubscribe.component').then(m => m.EmailsUnsubscribeComponent),
    data: { kind: 'saved-search' }
  },
  {
    path: 'emails/unsubscribe/weekly-digest',
    title: 'emailsUnsubscribe.title',
    loadComponent: () => import('./components/emails-unsubscribe/emails-unsubscribe.component').then(m => m.EmailsUnsubscribeComponent),
    data: { kind: 'weekly-digest' }
  },
  {
    path: 'emails/unsubscribe/network-messages',
    title: 'emailsUnsubscribe.title',
    loadComponent: () => import('./components/emails-unsubscribe/emails-unsubscribe.component').then(m => m.EmailsUnsubscribeComponent),
    data: { kind: 'network-messages' }
  },
  {
    path: 'emails/unsubscribe/network-notifications',
    title: 'emailsUnsubscribe.title',
    loadComponent: () => import('./components/emails-unsubscribe/emails-unsubscribe.component').then(m => m.EmailsUnsubscribeComponent),
    data: { kind: 'network-notifications' }
  },
  {
    // Documents a freelancer shares with an ESN, opened from the link without an account.
    path: 'documents-pack',
    title: 'compliance.pack.title',
    loadComponent: () => import('./components/compliance-pack/compliance-pack.component').then(m => m.CompliancePackComponent)
  },
  {
    // A CV profile a freelancer shares with an ESN, opened from the link without an account.
    path: 'shared-cv',
    title: 'cvShares.page.pageTitle',
    loadComponent: () => import('./components/shared-cv/shared-cv.component').then(m => m.SharedCvComponent)
  },
  {
    // Recruiter cancellation link sent with the booking confirmation email.
    path: 'book/cancel/:token',
    title: 'booking.public.cancelPromptTitle',
    loadComponent: () => import('./components/book/book.component').then(m => m.BookComponent)
  },
  {
    // A freelancer's booking link, opened by recruiters without an account.
    path: 'book/:slug',
    title: 'booking.public.pageTitle',
    loadComponent: () => import('./components/book/book.component').then(m => m.BookComponent)
  },
  {
    // A freelancer's public profile, opened from its link without an account.
    path: 'p/:slug',
    loadComponent: () => import('./components/public-profile/public-profile.component').then(m => m.PublicProfileComponent)
  },
  {
    path: 'dashboard',
    title: 'nav.dashboard',
    loadComponent: () => import('./components/dashboard/dashboard.component').then(m => m.DashboardComponent),
    canActivate: [authGuard, onboardingGuard, projectLinkGuard],
    runGuardsAndResolvers: 'paramsOrQueryParamsChange'
  },
  {
    path: 'offers',
    title: 'offers.title',
    loadComponent: () => import('./components/offers/offer-feed/offer-feed.component').then(m => m.OfferFeedComponent),
    canActivate: [authGuard, featureGuard('OFFER_FEED')]
  },
  {
    path: 'offers/sites',
    title: 'offers.sites.title',
    loadComponent: () => import('./components/offers/offer-sites/offer-sites.component').then(m => m.OfferSitesComponent),
    canActivate: [authGuard, featureGuard('OFFER_FEED')]
  },
  {
    path: 'offers/publishers/:name',
    title: 'offers.title',
    loadComponent: () => import('./components/offers/offer-publisher/offer-publisher.component').then(m => m.OfferPublisherComponent),
    canActivate: [authGuard, featureGuard('OFFER_FEED')]
  },
  {
    path: 'offers/:id',
    title: 'offers.title',
    loadComponent: () => import('./components/offers/offer-page/offer-page.component').then(m => m.OfferPageComponent),
    canActivate: [authGuard, featureGuard('OFFER_FEED')]
  },
  {
    path: 'profile',
    title: 'profile.title',
    canDeactivate: [unsavedChangesGuard],
    loadComponent: () => import('./components/profile/profile.component').then(m => m.ProfileComponent),
    canActivate: [authGuard]
  },
  {
    // The former timeline page is now the calendar's upcoming view.
    path: 'timeline',
    redirectTo: '/calendar?view=upcoming'
  },
  {
    path: 'calendar',
    title: 'calendar.title',
    loadComponent: () => import('./components/calendar/calendar.component').then(m => m.CalendarComponent),
    canActivate: [authGuard]
  },
  {
    path: 'welcome',
    title: 'onboarding.pageTitle',
    canDeactivate: [unsavedChangesGuard],
    loadComponent: () => import('./components/onboarding/onboarding.component').then(m => m.OnboardingComponent),
    canActivate: [authGuard]
  },
  {
    path: 'support',
    title: 'support.title',
    canDeactivate: [unsavedChangesGuard],
    loadComponent: () => import('./components/support/support.component').then(m => m.SupportComponent),
    canActivate: [authGuard]
  },
  {
    path: 'admin',
    title: 'admin.title',
    loadComponent: () => import('./components/admin/admin.component').then(m => m.AdminComponent),
    canActivate: [authGuard, adminGuard]
  },
  {
    path: 'review',
    title: 'review.title',
    loadComponent: () => import('./components/review/yearly-review.component').then(m => m.YearlyReviewComponent),
    canActivate: [authGuard, featureGuard('YEARLY_REVIEW')]
  },
  {
    path: 'documents',
    title: 'compliance.title',
    loadComponent: () => import('./components/compliance/compliance.component').then(m => m.ComplianceComponent),
    canActivate: [authGuard]
  },
  {
    // The missions in progress, with their activity reports to fill in.
    path: 'activity-reports',
    title: 'activityReportsPage.title',
    loadComponent: () => import('./components/activity-reports/activity-reports.component').then(m => m.ActivityReportsComponent),
    canActivate: [authGuard],
    canDeactivate: [unsavedChangesGuard]
  },
  {
    path: 'invoices',
    title: 'invoices.title',
    loadComponent: () => import('./components/invoices/invoices.component').then(m => m.InvoicesComponent),
    canActivate: [authGuard]
  },
  {
    path: 'expenses',
    title: 'expenses.title',
    loadComponent: () => import('./components/expenses/expenses.component').then(m => m.ExpensesComponent),
    canActivate: [authGuard]
  },
  {
    path: 'cashflow',
    title: 'cashflow.title',
    loadComponent: () => import('./components/cashflow/cashflow.component').then(m => m.CashflowComponent),
    canActivate: [authGuard]
  },
  {
    path: 'simulators',
    title: 'simulators.title',
    loadComponent: () => import('./components/simulators/simulators.component').then(m => m.SimulatorsComponent),
    canActivate: [authGuard]
  },
  {
    path: 'network',
    title: 'network.feed.title',
    pathMatch: 'full',
    loadComponent: () => import('./components/network/feed/network-feed.component').then(m => m.NetworkFeedComponent),
    canActivate: [authGuard, featureGuard('SOCIAL_NETWORK')]
  },
  {
    // The reader's conversations, and the one open beside them.
    path: 'network/messages',
    title: 'network.messages.title',
    loadComponent: () => import('./components/network/messages/messages-page.component').then(m => m.MessagesPageComponent),
    canActivate: [authGuard, featureGuard('SOCIAL_NETWORK')]
  },
  {
    path: 'network/messages/:id',
    title: 'network.messages.title',
    loadComponent: () => import('./components/network/messages/messages-page.component').then(m => m.MessagesPageComponent),
    canActivate: [authGuard, featureGuard('SOCIAL_NETWORK')]
  },
  {
    // A post's own page, its comments open.
    path: 'network/posts/:id',
    title: 'network.feed.title',
    loadComponent: () => import('./components/network/post-page/post-page.component').then(m => m.PostPageComponent),
    canActivate: [authGuard, featureGuard('SOCIAL_NETWORK')]
  },
  {
    path: 'network/tags/:tag',
    title: 'network.feed.title',
    loadComponent: () => import('./components/network/tag-page/tag-page.component').then(m => m.TagPageComponent),
    canActivate: [authGuard, featureGuard('SOCIAL_NETWORK')]
  },
  {
    path: 'network/notifications',
    title: 'network.notices.title',
    loadComponent: () => import('./components/network/notifications/network-notifications.component').then(m => m.NetworkNotificationsComponent),
    canActivate: [authGuard, featureGuard('SOCIAL_NETWORK')]
  },
  {
    // The drafts and the saved posts are tabs of the reader's own page; their former addresses lead there.
    path: 'network/drafts',
    title: 'network.drafts.title',
    children: [],
    canActivate: [authGuard, featureGuard('SOCIAL_NETWORK'), ownNetworkTab('drafts')]
  },
  {
    path: 'network/saved',
    title: 'network.savedPosts.title',
    children: [],
    canActivate: [authGuard, featureGuard('SOCIAL_NETWORK'), ownNetworkTab('saved')]
  },
  {
    // The 360° Company & ESN Reputation Hub.
    path: 'network/companies',
    title: 'network.companies.title',
    loadComponent: () => import('./components/network/company-reputation/company-reputation-hub.component').then(m => m.CompanyReputationHubComponent),
    canActivate: [authGuard, featureGuard('SOCIAL_NETWORK')]
  },
  {
    path: 'network/companies/:companyKey',
    title: 'network.companies.title',
    loadComponent: () => import('./components/network/company-reputation/company-reputation-hub.component').then(m => m.CompanyReputationHubComponent),
    canActivate: [authGuard, featureGuard('SOCIAL_NETWORK')]
  },
  {
    // The network's communities, and each community's page.
    path: 'network/communities',
    title: 'network.communities.title',
    loadComponent: () => import('./components/network/communities/network-communities.component').then(m => m.NetworkCommunitiesComponent),
    canActivate: [authGuard, featureGuard('SOCIAL_NETWORK')]
  },
  {
    path: 'network/communities/:slug',
    title: 'network.communities.title',
    loadComponent: () => import('./components/network/communities/network-community.component').then(m => m.NetworkCommunityComponent),
    canActivate: [authGuard, featureGuard('SOCIAL_NETWORK')]
  },
  {
    // The network's events, and each event's page.
    path: 'network/events',
    title: 'network.events.title',
    loadComponent: () => import('./components/network/events/network-events.component').then(m => m.NetworkEventsComponent),
    canActivate: [authGuard, featureGuard('SOCIAL_NETWORK')]
  },
  {
    path: 'network/events/:id',
    title: 'network.events.title',
    loadComponent: () => import('./components/network/events/network-event.component').then(m => m.NetworkEventComponent),
    canActivate: [authGuard, featureGuard('SOCIAL_NETWORK')]
  },
  {
    // The ideas board, and one idea shown first.
    path: 'network/ideas',
    title: 'network.ideas.title',
    loadComponent: () => import('./components/network/ideas/network-ideas.component').then(m => m.NetworkIdeasComponent),
    canActivate: [authGuard, featureGuard('SOCIAL_NETWORK')]
  },
  {
    path: 'network/ideas/:id',
    title: 'network.ideas.title',
    loadComponent: () => import('./components/network/ideas/network-ideas.component').then(m => m.NetworkIdeasComponent),
    canActivate: [authGuard, featureGuard('SOCIAL_NETWORK')]
  },
  {
    // The network's search results: members, posts and tags for what was typed (`?q=`), a tab in `?tab=`.
    path: 'network/search',
    title: 'network.search.title',
    loadComponent: () => import('./components/network/search-results/network-search-results.component').then(m => m.NetworkSearchResultsComponent),
    canActivate: [authGuard, featureGuard('SOCIAL_NETWORK')]
  },
  {
    path: 'network/members',
    title: 'network.directory.title',
    loadComponent: () => import('./components/network/member-directory/member-directory.component').then(m => m.MemberDirectoryComponent),
    canActivate: [authGuard, featureGuard('SOCIAL_NETWORK')]
  },
  {
    // A member's page in the member network, for members.
    path: 'm/:handle',
    title: 'network.feed.title',
    loadComponent: () => import('./components/network/member-page/member-page.component').then(m => m.MemberPageComponent),
    canActivate: [authGuard, featureGuard('SOCIAL_NETWORK')]
  },
  {
    path: 'quotes',
    title: 'quotes.title',
    loadComponent: () => import('./components/quotes/quotes.component').then(m => m.QuotesComponent),
    canActivate: [authGuard]
  },
  {
    path: 'archive',
    title: 'archive.title',
    loadComponent: () => import('./components/archive/archive.component').then(m => m.ArchiveComponent),
    canActivate: [authGuard]
  },
  {
    path: 'projects',
    title: 'projects.title',
    loadChildren: () => import('./components/projects/projects.routes').then(m => m.projectRoutes),
    canActivate: [authGuard]
  },
  {
    path: 'clients',
    title: 'clients.title',
    loadChildren: () => import('./components/clients/clients.routes').then(m => m.clientRoutes),
    canActivate: [authGuard]
  },
  {
    path: 'contacts',
    title: 'contacts.title',
    loadChildren: () => import('./components/contacts/contacts.routes').then(m => m.contactRoutes),
    canActivate: [authGuard]
  },
  {
    path: 'sources',
    title: 'sources.title',
    loadChildren: () => import('./components/sources/sources.routes').then(m => m.sourceRoutes),
    canActivate: [authGuard]
  },
  {
    path: '404',
    title: 'errors.notFoundTitle',
    loadComponent: () => import('./components/error/not-found/not-found.component').then(m => m.NotFoundComponent)
  },
  {
    path: '**',
    title: 'errors.notFoundTitle',
    loadComponent: () => import('./components/error/not-found/not-found.component').then(m => m.NotFoundComponent)
  }
];
