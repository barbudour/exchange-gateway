// Правила архитектуры фронта: слои не тянут друг друга вверх, циклических
// зависимостей и «висячих» импортов нет. Проверяется шагом `npm run arch`
// в scripts/check.sh.
module.exports = {
  forbidden: [
    {
      name: "no-circular",
      severity: "error",
      comment: "Циклические зависимости между модулями.",
      from: {},
      to: { circular: true },
    },
    {
      name: "no-unresolvable",
      severity: "error",
      comment: "Импорт, который не разрешается в файл проекта или в зависимость.",
      from: {},
      to: { couldNotResolve: true },
    },
    {
      name: "api-not-to-pages",
      severity: "error",
      comment: "Слой api не знает о страницах.",
      from: { path: "^src/api/" },
      to: { path: "^src/pages/" },
    },
    {
      name: "lib-not-to-pages",
      severity: "error",
      comment: "Общие помощники не зависят от конкретных страниц.",
      from: { path: "^src/lib/" },
      to: { path: "^src/pages/" },
    },
    {
      name: "pages-not-to-e2e",
      severity: "error",
      comment: "Код приложения не тянет тестовые помощники.",
      from: { path: "^src/" },
      to: { path: "^e2e/" },
    },
    {
      name: "no-orphans",
      severity: "error",
      comment: "Модуль, до которого никто не дотягивается.",
      from: {
        orphan: true,
        pathNot: ["\\.d\\.ts$", "(^|/)tsconfig\\.json$", "(^|/)\\.[^/]+\\.(js|cjs|mjs|json)$"],
      },
      to: {},
    },
    {
      name: "no-dev-deps",
      severity: "error",
      comment: "Код фронта не импортирует devDependencies.",
      from: { path: "^src/" },
      to: { dependencyTypes: ["npm-dev"] },
    },
  ],
  options: {
    doNotFollow: { path: "node_modules" },
    exclude: { path: "(^|/)node_modules($|/)" },
    tsPreCompilationDeps: true,
    tsConfig: { fileName: "tsconfig.json" },
  },
};
