// Мутационное тестирование чистой логики фронта (vitest). Гоняется отдельной
// задачей `npm run mutate`: медленно, поэтому не входит в check.sh по умолчанию.
export default {
  testRunner: "vitest",
  mutate: ["src/api/client.ts", "src/api/types.ts", "src/lib/useAsync.ts"],
  coverageAnalysis: "perTest",
  reporters: ["clear-text", "json", "progress"],
  jsonReporter: { fileName: "reports/mutation/mutation.json" },
  thresholds: { high: 80, low: 60, break: 50 },
  tempDirName: ".stryker-tmp",
  mutateIdleTimeout: 120000,
};
