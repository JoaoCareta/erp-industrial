import js from "@eslint/js";
import globals from "globals";
import reactHooks from "eslint-plugin-react-hooks";
import sonarjs from "eslint-plugin-sonarjs";
import tseslint from "typescript-eslint";

const contexts = [
  "access",
  "costs",
  "dashboard",
  "engineering",
  "outsourcing",
  "planning",
  "production",
  "purchasing",
  "sales",
  "stock",
];

/** Cada contexto conversa com os outros só pelo `index.ts` público e usa `shared/` para o resto. */
const boundaries = contexts.map((context) => ({
  files: [`src/${context}/**/*.{ts,tsx}`],
  rules: {
    "no-restricted-imports": [
      "error",
      {
        patterns: [
          { group: ["**/app/**", "../app", "../../app"], message: "Contextos não dependem do shell da aplicação." },
          ...contexts
            .filter((other) => other !== context)
            .map((other) => ({
              group: [`**/${other}/*`, `!**/${other}/index`],
              message: `Use o contrato público de ${other} (${other}/index.ts).`,
            })),
        ],
      },
    ],
  },
}));

export default tseslint.config(
  { ignores: ["dist", "coverage", "node_modules", "test-results", "src/shared/api/schema.d.ts"] },
  js.configs.recommended,
  ...tseslint.configs.strict,
  // As mesmas regras do SonarCloud no código de produção: o smell aparece no Fast, não depois do merge.
  // Testes ficam de fora (o Sonar aplica outro conjunto a eles); o CI ainda barra issue nova no PR.
  { ...sonarjs.configs.recommended, files: ["src/**/*.{ts,tsx}"] },
  {
    files: ["**/*.{ts,tsx}"],
    languageOptions: { globals: { ...globals.browser } },
    plugins: { "react-hooks": reactHooks },
    rules: {
      ...reactHooks.configs.recommended.rules,
      "@typescript-eslint/no-non-null-assertion": "error",
      "max-lines": ["error", { max: 200, skipBlankLines: true, skipComments: true }],
      "max-lines-per-function": ["error", { max: 120, skipBlankLines: true, skipComments: true }],
      "max-params": ["error", 4],
      complexity: ["error", 12],
    },
  },
  {
    // Regras que dependem dos tipos, iguais às que o SonarCloud aplica (typescript:S6582).
    files: ["src/**/*.{ts,tsx}"],
    languageOptions: { parserOptions: { projectService: true, tsconfigRootDir: import.meta.dirname } },
    rules: {
      "@typescript-eslint/prefer-optional-chain": "error",
      // Com tipos, estas regras do sonarjs passam a rodar, mas o perfil do SonarCloud não as aplica aqui.
      "sonarjs/deprecation": "off",
      "sonarjs/different-types-comparison": "off",
      "sonarjs/function-return-type": "off",
    },
  },
  {
    files: ["src/**/*.{ts,tsx}"],
    ignores: ["src/shared/api/**"],
    rules: {
      "no-restricted-globals": [
        "error",
        { name: "fetch", message: "Use shared/api/http.ts." },
        { name: "sessionStorage", message: "Use shared/commands." },
        { name: "localStorage", message: "Use app/plantPreference.ts." },
      ],
    },
  },
  {
    files: ["src/shared/commands/**", "src/app/plantPreference.ts"],
    rules: { "no-restricted-globals": "off" },
  },
  {
    files: ["src/shared/**/*.{ts,tsx}"],
    rules: {
      "no-restricted-imports": [
        "error",
        {
          patterns: [
            {
              group: contexts.map((c) => `**/${c}/**`).concat("**/app/**"),
              message: "shared/ não depende de contextos nem do shell.",
            },
          ],
        },
      ],
    },
  },
  ...boundaries,
  {
    files: ["tests/**", "e2e/**", "operations/**"],
    languageOptions: { globals: { ...globals.browser, ...globals.node } },
    rules: {
      // Cenários de teste são roteiros lineares: tamanho e ramos acompanham a história contada.
      "max-lines": "off",
      "max-lines-per-function": "off",
      "max-params": "off",
      complexity: "off",
      "@typescript-eslint/no-non-null-assertion": "off",
      "@typescript-eslint/no-explicit-any": "off",
    },
  },
);
