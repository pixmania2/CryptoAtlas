import { Routes } from '@angular/router';

export const routes: Routes = [
  { path: '', pathMatch: 'full', title: 'Applications · Crypto Atlas', loadComponent: () => import('./applications').then((m) => m.Applications) },
  { path: 'map', title: 'Map · Crypto Atlas', loadComponent: () => import('./map/map').then((m) => m.MapPage) },
  { path: 'applications/:application/results', title: 'Results · Crypto Atlas', loadComponent: () => import('./results/results').then((m) => m.ResultsPage) },
  { path: 'applications/:application/inventory', title: 'Inventory · Crypto Atlas', loadComponent: () => import('./inventory').then((m) => m.Inventory) },
  { path: 'applications/:application/findings/:finding', title: 'Finding · Crypto Atlas', loadComponent: () => import('./finding').then((m) => m.FindingPage) },
  { path: 'applications/:application/coverage', title: 'Coverage · Crypto Atlas', loadComponent: () => import('./coverage').then((m) => m.CoveragePage) },
  { path: 'applications/:application/exposure', title: 'Exposure · Crypto Atlas', loadComponent: () => import('./risk/exposure').then((m) => m.ExposurePage) },
  { path: 'applications/:application/planner', title: 'Planner · Crypto Atlas', loadComponent: () => import('./risk/planner').then((m) => m.PlannerPage) },
  { path: 'applications/:application/fixes', title: 'Fix lab · Crypto Atlas', loadComponent: () => import('./fix/lab').then((m) => m.FixLabPage) },
  { path: 'applications/:application/history', title: 'History · Crypto Atlas', loadComponent: () => import('./history/history').then((m) => m.HistoryPage) },
  { path: 'fixes/:fix', title: 'Fix · Crypto Atlas', loadComponent: () => import('./fix/fix').then((m) => m.FixPage) },
  { path: 'activity', title: 'Activity · Crypto Atlas', loadComponent: () => import('./activity').then((m) => m.Activity) },
  { path: 'team', title: 'Team · Crypto Atlas', loadComponent: () => import('./team').then((m) => m.TeamPage) },
  { path: '**', redirectTo: '' },
];
