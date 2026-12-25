import AxeBuilder from '@axe-core/playwright';
import { Page, expect, test } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const LAB = process.env['ATLAS_LAB'] ?? resolve(import.meta.dirname, '../../lab');
const NAME = `Browser test ${Date.now()}`;

test.describe.configure({ mode: 'serial' });

let page: Page;
const complaints: string[] = [];

test.beforeAll(async ({ browser }) => {
  const context = await browser.newContext({ viewport: { width: 1536, height: 864 } }); // axe needs one of its own
  page = await context.newPage();
  page.on('console', (m) => m.type() === 'error' && !/40[01] \(/.test(m.text()) && complaints.push(m.text()));
  page.on('pageerror', (e) => complaints.push(e.message));
});

test.afterAll(async () => {
  // Leaves nothing behind when a test failed half way.
  for (const a of await (await page.request.get('/api/applications')).json()) {
    if (a.name === NAME) {
      await page.request.delete(`/api/applications/${a.id}`);
    }
  }
  await page.context().close();
});

/** Fails on any problem that the axe rules find, in both colour schemes. */
async function accessible(): Promise<void> {
  for (const colorScheme of ['light', 'dark'] as const) {
    await page.emulateMedia({ colorScheme });
    const { violations } = await new AxeBuilder({ page }).analyze();
    expect(violations.map((v) => `${colorScheme}: ${v.id}: ${v.nodes.map((n) => n.target.join(' ')).join(', ')}`)).toEqual([]);
  }
  await page.emulateMedia({ colorScheme: null });
}

test('adds a project folder and explains a wrong one', async () => {
  await page.goto('/');
  await expect(page.getByRole('heading', { name: 'Applications', exact: true })).toBeVisible();
  const add = page.getByRole('button', { name: 'Add an application' });
  await expect(add.or(page.getByRole('heading', { name: 'Add your first application' }))).toBeVisible();
  if (await add.isVisible()) {
    await add.click();
  }
  await page.getByLabel('Project folder').fill(resolve(LAB, 'nowhere'));
  await page.getByRole('button', { name: 'Add', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('There is no folder at');
  await page.getByLabel('Project folder').fill(LAB);
  await page.getByLabel('Name', { exact: true }).fill(NAME);
  await accessible();
  await page.getByRole('button', { name: 'Add', exact: true }).click();
  await expect(page.getByRole('heading', { name: `Scan ${NAME}` })).toBeVisible();
});

test('scans it and shows the result without a reload', async () => {
  await accessible();
  await page.getByRole('button', { name: 'Start the scan' }).click();
  const card = page.getByRole('article', { name: NAME });
  await expect(card.getByRole('button', { name: 'Cancel' })).toBeVisible();
  await expect(card.getByRole('link', { name: /uses of cryptography/ })).toBeVisible({ timeout: 100_000 });
  await expect(card.getByText('weak today').last()).toBeVisible();
  await accessible();
});

test('tells the result in five views', async () => {
  await page.getByRole('article', { name: NAME }).getByRole('link', { name: 'See the results' }).click();
  await expect(page.getByRole('heading', { name: /^\d+ uses of cryptography in/ })).toBeVisible();
  await expect(page.locator('canvas')).toBeVisible();
  const views = page.getByRole('navigation', { name: 'Views of the result' });
  await accessible();

  await views.getByRole('button', { name: 'Where' }).click();
  await expect(page.locator('.tag', { hasText: 'gateway' })).toBeVisible();
  await views.getByRole('button', { name: 'What' }).click();
  await expect(page.locator('.tag', { hasText: 'weak today' })).toBeVisible();

  await views.getByRole('button', { name: 'Q-Day' }).click();
  const title = page.getByRole('heading', { name: /still matter after/ });
  const open = async () => Number((await title.textContent())!.match(/\d+/)![0]);
  await page.getByLabel(/^Q-Day, the year/).fill('2028');
  await expect(title).toContainText('after 2028');
  const early = await open();
  await page.getByLabel(/^Q-Day, the year/).fill('2055');
  await expect(title).toContainText('after 2055');
  expect(await open()).toBeLessThan(early);

  await views.getByRole('button', { name: 'Plan' }).click();
  const work = page.getByRole('slider', { name: /months of work/ });
  await work.fill('0');
  const replaced = page.locator('dd').first();
  await expect(replaced).toHaveText(/^0 of \d+$/);
  await work.fill((await work.getAttribute('max'))!);
  await expect(replaced).toHaveText(/^(\d+) of \1$/);
  await accessible();
});

test('opens the evidence of a solid', async () => {
  await page.getByRole('navigation', { name: 'Views of the result' }).getByRole('button', { name: 'What' }).click();
  await expect(page.locator('.tag', { hasText: 'weak today' })).toBeVisible();
  await page.waitForTimeout(2500); // until the solids have arrived
  const box = (await page.locator('canvas').boundingBox())!;
  const tip = page.locator('.tip');
  for (let y = 0.3; y < 0.75 && !(await tip.isVisible()); y += 0.02) {
    await page.mouse.move(box.x + box.width * 0.56, box.y + box.height * y);
  }
  await expect(tip).toBeVisible();
  const name = await tip.locator('b').textContent();
  await page.mouse.down();
  await page.mouse.up();
  await expect(page).toHaveURL(/\/findings\/CA-/);
  await expect(page.getByRole('heading', { name: name!, exact: true }).first()).toBeVisible();
  await page.goto('/');
});

test('filters the inventory, keeps the filter in the address and goes back', async () => {
  await page.getByRole('article', { name: NAME }).getByRole('link', { name: /uses of cryptography/ }).click();
  const status = page.getByRole('status');
  await expect(status).toHaveText(/^\s*\d+ findings\s*$/);
  const all = await status.textContent();
  await page.getByRole('checkbox', { name: 'Weak today' }).check();
  await expect(page).toHaveURL(/verdict=WEAK/);
  await expect(status).not.toHaveText(all!);
  const weak = await status.textContent();
  await page.getByLabel('Search').fill('LedgerHash');
  await expect(status).not.toHaveText(weak!);
  await page.goBack();
  await expect(status).toHaveText(all!);
  await accessible();
});

test('downloads the inventory', async () => {
  const [file] = await Promise.all([page.waitForEvent('download'), page.getByRole('link', { name: 'CBOM' }).click()]);
  const bom = JSON.parse(readFileSync(await file.path(), 'utf8'));
  expect(bom.specVersion).toBe('1.7');
  expect(bom.components.length).toBeGreaterThan(20);
});

test('shows why a finding is believed', async () => {
  await page.getByLabel('Search').fill('BatchDigest hidden');
  await expect(page.getByRole('status')).toHaveText('1 finding');
  await page.locator('tbody a').first().click();
  await expect(page.getByRole('heading', { name: 'Evidence' })).toBeVisible();
  for (const kind of ['Source code', 'Compiled code', 'Settings and keys', 'Running program', 'Server answers']) {
    await expect(page.getByRole('heading', { name: kind })).toBeVisible();
  }
  await expect(page.locator('li.here')).toContainText('MessageDigest.getInstance(name)');
  await accessible();
});

test('shows what a language model would get before anything is sent', async () => {
  const { model } = await (await page.request.get('/api/ai')).json();
  test.skip(!model, 'needs a language model; docs/ai.md says how to choose one');
  test.setTimeout(700_000); // a model without a graphics card is slow
  await page.getByRole('link', { name: 'Inventory', exact: true }).click();
  await page.getByLabel('Search').fill('.py MD5');
  await page.locator('tbody a').first().click();
  await page.getByRole('button', { name: 'Let AI explain this' }).click();
  await page.getByText('Read all of it').click();
  await expect(page.getByText('Verdict: broken or too weak today')).toBeVisible();
  await accessible();
  await page.getByRole('button', { name: 'Send it' }).click();
  await expect(page.getByText('has not checked it')).toBeVisible({ timeout: 600_000 });
  await accessible();
  await page.getByRole('button', { name: 'Let AI draft a change' }).click();
  await expect(page.getByRole('button', { name: 'Send it and test the draft' })).toBeVisible();
  await accessible();
});

test('shows on the map what a certificate change can affect', async () => {
  await page.goto('/');
  await page.getByRole('article', { name: NAME }).getByRole('link', { name: 'Open the map' }).click();
  await expect(page.locator('canvas').first()).toBeVisible();
  await page.getByRole('button', { name: 'CN=localhost' }).click();
  const panel = page.getByRole('complementary', { name: 'CN=localhost' });
  await expect(panel.getByRole('heading', { name: 'A change here can affect' })).toBeVisible();
  await expect(panel.getByRole('button', { name: /pay service$/ })).toBeVisible();
  await accessible();
  await panel.getByRole('link', { name: /See \d+ findings/ }).click();
  await expect(page.getByRole('status')).toHaveText(/^\s*\d findings\s*$/);
  await page.goBack();
});

test('chooses a node by clicking the drawing', async () => {
  await page.getByRole('button', { name: 'Fit' }).click();
  const name = page.locator('.name', { hasText: 'localhost:8443' });
  await expect(name).toBeVisible();
  await page.waitForTimeout(2500); // until the solids have arrived
  const box = (await name.boundingBox())!;
  await page.mouse.click(box.x + box.width / 2, box.y - 32); // its solid stands above its name
  await expect(page.getByRole('heading', { name: 'localhost:8443' })).toBeVisible();
  await expect(page.locator('.name.chosen')).toHaveText('localhost:8443');
  await page.getByRole('button', { name: 'Show everything' }).click();
  await expect(page.getByLabel('Find on the map')).toBeVisible();
});

test('says what the scan could not see', async () => {
  await page.getByRole('link', { name: 'Coverage' }).click();
  await expect(page.getByRole('heading', { name: 'What the scan did not see' })).toBeVisible();
  await expect(page.getByText('No recording of the running program was given')).toBeVisible();
  await accessible();
});

test('shows what becomes readable, and traces a score to its inputs', async () => {
  await page.getByRole('link', { name: 'Exposure' }).click();
  await expect(page.getByRole('heading', { name: 'What is recorded now must stay secret until' })).toBeVisible();
  const chosen = page.locator('table.cases td.chosen').first();
  const before = Number((await chosen.textContent())!.replace(',', ''));
  await page.getByRole('slider').fill('2032');
  await expect(async () => expect(Number((await chosen.textContent())!.replace(',', ''))).toBeGreaterThan(before)).toPass();
  await page.getByRole('button', { name: /^Middle/ }).click();
  await expect(chosen).toHaveText(before.toLocaleString('en'));

  await page.getByRole('button', { name: /^Working of/ }).first().click();
  const working = page.locator('atlas-working');
  const [, v, p, w, e, rest, c, result] = (await working.locator('p').first().textContent())!.match(/100 × ([\d.]+) × ([\d.]+) × \(([\d.]+) × ([\d.]+) \+ ([\d.]+) × ([\d.]+)\) = ([\d.]+)/)!.map(Number);
  expect(Math.abs(100 * v * p * (w * e + rest * c) - result)).toBeLessThan(0.1);
  await expect(working.getByRole('row')).not.toHaveCount(0);
  await accessible();
});

test('scores a part again after someone says how critical it is', async () => {
  const field = page.getByLabel('Criticality, pay');
  const total = page.locator('table.cases td.chosen').first();
  const before = await total.textContent();
  await field.fill('0.1');
  await field.blur();
  await expect(total).not.toHaveText(before!);
  await expect(field.locator('xpath=following-sibling::small')).toHaveText('Set here');
  await field.fill('7');
  await field.blur();
  await expect(page.getByRole('alert')).toContainText('from 0 to 1');
  await field.fill('');
  await field.blur();
  await expect(total).toHaveText(before!);
});

test('lists what can be fixed and gives a written plan for the rest', async () => {
  await page.getByRole('link', { name: 'Fix lab' }).click();
  await expect(page.getByRole('heading', { name: 'Fix lab', exact: true })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Replace an old hash by SHA-256', exact: true })).toBeVisible();
  await accessible();

  await page.getByRole('link', { name: 'Inventory', exact: true }).click();
  await page.getByLabel('Search').fill('PartnerSignature');
  await expect(page.locator('tbody tr').first()).toContainText('PartnerSignature');
  await page.locator('tbody a').first().click();
  await expect(page.getByRole('heading', { name: 'Fix', exact: true })).toBeVisible();
  await expect(page.getByText('Written plan.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Test this fix' })).toHaveCount(0);
  await accessible();
});

test('tests a fix, cancels one and shows the evidence', async () => {
  test.skip(!process.env['ATLAS_TEST_DOCKER'], 'needs Docker; set ATLAS_TEST_DOCKER=true');
  test.setTimeout(400_000);
  await page.getByRole('link', { name: 'Inventory', exact: true }).click();
  await page.getByLabel('Search').fill('make-keys.sh');
  await expect(page.locator('tbody tr').first()).toContainText('make-keys.sh');
  await page.locator('tbody a', { hasText: 'RSA-1024' }).first().click();
  await page.getByRole('button', { name: 'Test this fix' }).click();
  await page.getByRole('button', { name: 'Cancel' }).click();
  await expect(page.getByText('This was cancelled before it was finished.')).toBeVisible();
  await page.getByRole('link', { name: 'RSA-1024' }).click();
  await page.getByRole('button', { name: 'Test it again' }).click();
  await expect(page.getByRole('heading', { name: 'All six steps passed' })).toBeVisible({ timeout: 360_000 });
  await expect(page.getByRole('button', { name: 'Create a branch' })).toBeVisible(); // not pressed, because the lab is part of this repository
  await expect(page.getByLabel('The change, as a diff')).toContainText('openssl genrsa -out backup.key 3072');
  await accessible();
  const [file] = await Promise.all([page.waitForEvent('download'), page.getByRole('link', { name: 'Download the evidence' }).click()]);
  expect(readFileSync(await file.path(), 'utf8')).toContain('3072');
});

test('plans the work, answers what-if questions and compares plans', async () => {
  await page.getByRole('link', { name: 'Planner' }).click();
  const lead = page.getByRole('status').first();
  await expect(lead).toContainText('if nothing is done');
  const first = await lead.textContent();
  await accessible();
  await page.getByLabel('Name for this plan').fill('Small team');
  await page.getByRole('button', { name: 'Keep this plan' }).click();
  await expect(page.getByRole('row', { name: /^Small team/ })).toBeVisible();

  await page.getByLabel('Working days a month for this').fill('5');
  await page.getByLabel('Working days a month for this').blur();
  await expect(lead).not.toHaveText(first!);
  await page.getByText('Delay a part, or leave it out').click();
  await page.getByRole('checkbox', { name: 'ledger will be switched off' }).check();
  await expect(page.getByRole('article').getByText('in ledger')).toHaveCount(0);
  await page.getByRole('button', { name: 'Show in the chart for Small team' }).click();
  await expect(page.locator('atlas-curve svg').getByText('Small team')).toBeVisible();
  await accessible();
  await page.getByRole('button', { name: 'Open Small team' }).click();
  await expect(lead).toHaveText(first!);
  await page.getByRole('button', { name: 'Remove Small team' }).click();
  await expect(page.getByRole('row', { name: /^Small team/ })).toHaveCount(0);
});

test('replays the past and compares any two moments', async () => {
  await page.getByRole('link', { name: 'History' }).click();
  await expect(page.getByRole('heading', { name: 'Uses of cryptography over time' })).toBeVisible();
  await expect(page.getByRole('button', { name: /^Scan \d+, / })).toHaveCount(1);
  await page.getByLabel('Look at').selectOption('COMMITS');
  await page.getByRole('button', { name: 'Replay the past' }).click();
  await expect(page.getByRole('button', { name: 'Replay again' })).toBeVisible({ timeout: 100_000 });
  const columns = page.locator('atlas-timeline button');
  expect(await columns.count()).toBeGreaterThan(1);
  await expect(page.getByText(/^\d+ came, \d+ went/)).toBeVisible();
  await accessible();

  await columns.first().click();
  await expect(columns.first()).toHaveAttribute('aria-pressed', 'true');
  await expect(page.getByRole('combobox', { name: 'From' })).toHaveValue('');
  await expect(page.getByText(/, commit [0-9a-f]{10}: /).first()).toBeVisible();
  await expect(page.getByText('The gate stops it').first()).toBeVisible();
  await page.getByText('Show the numbers as a table').click();
  await expect(page.getByRole('region', { name: 'Numbers for each moment' }).getByRole('row')).toHaveCount((await columns.count()) + 1);
  await accessible();
  await page.goBack();
});

test('works on a narrow screen', async () => {
  await page.setViewportSize({ width: 390, height: 844 });
  for (const path of ['/', '/map', '/activity', '/team', page.url(), page.url().replace('planner', 'exposure'), page.url().replace('planner', 'results'), page.url().replace('planner', 'fixes'), page.url().replace('planner', 'coverage'), page.url().replace('planner', 'history'), page.url().replace('planner', 'inventory')]) {
    await page.goto(path);
    await expect(page.getByRole('heading').first()).toBeVisible();
    if (path.includes('applications') && !/(results|inventory)$/.test(path)) {
      await expect(page.locator('.lead')).toBeVisible();
    }
    expect(await page.evaluate(() => Math.max(document.documentElement.scrollWidth, document.querySelector('main')!.scrollWidth))).toBeLessThanOrEqual(390);
  }
  await page.setViewportSize({ width: 1536, height: 864 });
});

test('turns the login on, gives each role its own work, and turns it off again', async () => {
  test.skip((await (await page.request.get('/api/session')).json()).team, 'this server already has accounts');
  const password = 'correct horse battery';
  await page.goto('/team');
  await accessible();
  await page.getByLabel('Name', { exact: true }).fill('ada');
  await page.getByLabel('Password, at least 12 characters', { exact: true }).fill(password);
  await page.getByRole('button', { name: 'Turn the login on' }).click();
  await expect(page.getByText('You are ada')).toBeVisible();
  try {
    await page.getByLabel('Name', { exact: true }).fill('vera');
    await page.getByLabel('Password, at least 12 characters', { exact: true }).fill(password);
    await page.getByRole('button', { name: 'Add the account' }).click();
    await expect(page.getByRole('row', { name: /vera/ })).toBeVisible();
    await page.getByLabel('What is it for?').fill('assistant');
    await page.getByRole('button', { name: 'Make a token' }).click();
    await expect(page.getByText(/^atlas_/)).toBeVisible();
    await accessible();

    await page.getByRole('button', { name: 'Sign out' }).click();
    await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible();
    await expect(page.getByRole('link', { name: 'Map' })).toHaveCount(0);
    await accessible();
    await page.getByLabel('Name').fill('vera');
    await page.getByLabel('Password').fill('not her password');
    await page.getByRole('button', { name: 'Sign in' }).click();
    await expect(page.getByRole('alert')).toBeVisible();
    await page.getByLabel('Password').fill(password);
    await page.getByRole('button', { name: 'Sign in' }).click();
    await page.getByRole('link', { name: 'Applications' }).click();
    const card = page.getByRole('article', { name: NAME });
    await expect(card.getByRole('link', { name: 'See the results' })).toBeVisible();
    await expect(card.getByRole('button')).toHaveCount(0);
  } finally {
    await page.request.post('/api/session', { data: { name: 'ada', password } });
    // Leaves no login behind when something failed half way. The last account is the one that is signed in.
    const accounts: { id: number; name: string }[] = await (await page.request.get('/api/accounts')).json();
    for (const a of accounts.filter((a) => a.name !== 'ada')) {
      await page.request.delete(`/api/accounts/${a.id}`);
    }
  }
  await page.goto('/team');
  await page.getByRole('button', { name: 'Remove ada' }).click();
  await page.getByRole('alertdialog').getByRole('button', { name: 'Remove' }).click();
  await expect(page.getByText('Only you, for now')).toBeVisible();
});

test('removes the application after asking', async () => {
  await page.goto('/');
  const card = page.getByRole('article', { name: NAME });
  await card.getByRole('button', { name: 'Remove' }).click();
  await page.getByRole('alertdialog').getByRole('button', { name: 'Remove' }).click();
  await expect(card).toBeHidden();
  await page.getByRole('link', { name: 'Activity' }).click();
  await expect(page.getByRole('cell', { name: NAME }).first()).toBeVisible();
  await accessible();
  expect(complaints).toEqual([]);
});
