import { test, expect } from '@playwright/test';

test.describe('RailGo Phase 9 Playwright E2E Release Gate', () => {
  test('unauthenticated protected routes redirect to login cleanly', async ({ page }) => {
    await page.goto('/my-bookings');
    await expect(page).toHaveURL(/\/login\?redirect=/);

    await page.goto('/admin/dashboard');
    await expect(page).toHaveURL(/\/login/);
  });

  test('public search works and admin dashboard + audit logs load without runtime errors', async ({ page }) => {
    const pageErrors = [];
    page.on('pageerror', (err) => pageErrors.push(err.message));

    await page.goto('/');
    await expect(page.getByRole('heading', { name: /Travel farther\. Book smarter\./i })).toBeVisible();
    await page.getByRole('button', { name: 'Search', exact: true }).click();
    await expect(page).toHaveURL(/\/search\?from=/);

    const adminEmail = process.env.E2E_ADMIN_EMAIL || 'admin@railgo.test';
    const adminPassword = process.env.E2E_ADMIN_PASSWORD || 'AdminPass123!';

    await page.goto('/login');
    await page.getByPlaceholder('name@example.com').fill(adminEmail);
    await page.getByPlaceholder('••••••••').fill(adminPassword);
    await page.getByRole('button', { name: /Sign In/i }).click();

    await page.waitForURL(/\/admin\/dashboard|\/$/);
    await page.goto('/admin/dashboard');
    await expect(page.getByText(/System Intelligence & Reconciliation/i)).toBeVisible();
    await expect(page.getByText('Seat-Leg Occupancy', { exact: true })).toBeVisible();

    await page.goto('/admin/audit-logs');
    await expect(page.getByText(/Immutable Admin Audit Trail/i)).toBeVisible();

    expect(pageErrors).toEqual([]);
  });
});
