export default {
  rules: {
    "type-enum": [2, "always", ["feat", "fix", "docs", "chore", "test", "refactor", "build", "ci", "perf"]],
    "subject-empty": [2, "never"],
    "header-max-length": [2, "always", 100],
  },
};
