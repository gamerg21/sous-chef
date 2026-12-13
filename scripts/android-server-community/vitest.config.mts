import { defineConfig } from 'vitest/config';

export default defineConfig({
  test: { environment: 'node', include: ['scripts/android-server-community/fixture.test.mts'], testTimeout: 120_000 },
});
