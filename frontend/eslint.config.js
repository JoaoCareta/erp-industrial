import js from "@eslint/js";
import { defineConfig } from "eslint/config";
import globals from "globals";
import reactHooks from "eslint-plugin-react-hooks";
import sonarjs from "eslint-plugin-sonarjs";
import tseslint from "typescript-eslint";
import contractTypes from "./contract-types.mjs";

// As fronteiras entre contextos não são regra de lint: cada pacote de packages/ exporta só o index.ts, e o
// tests/package-graph.test.ts confere a dependência declarada contra a importada.
// Nome de campo que guarda dinheiro ou taxa: a conta com ele (BigInt, arredondamento) mora nos helpers de @erp/shared.
const MONEY_NAME = "/cents|price|amount|cost|bps|fee|rate|reference|total|commission|payment|tax|margin/i";
const MONEY_MESSAGE = "Conta de dinheiro só nos helpers de @erp/shared.";
const MONEY_TEXT = "Dinheiro se formata com @erp/shared.";
// Falha de leitura trocada por lista vazia ou por zero: a tela diria "não há nada" sem ter lido.
const SILENT_READ = "A falha de leitura não vira lista vazia nem zero: use useRows, de @erp/shared.";
const NO_ROWS = "[alternate.type='ArrayExpression'][alternate.elements.length=0]";
const IS_ARRAY = "[callee.object.name='Array'][callee.property.name='isArray']";
const FAILED = "[operator='==='][right.value='error']";
const READ = "[operator='!=='][right.value='error']";
// A lista vazia, o zero ou a constante que faz as vezes deles.
const nothing = (side) =>
  `:matches([${side}.elements.length=0], [${side}.value=0], [${side}.name=/^[A-Z][A-Z0-9_]*$/])`;
const SILENT_READS = [
  `ConditionalExpression${NO_ROWS} > CallExpression.test${IS_ARRAY}`,
  `ConditionalExpression${NO_ROWS} > LogicalExpression.test > CallExpression${IS_ARRAY}`,
  `LogicalExpression[right.type='ArrayExpression'][right.elements.length=0] BinaryExpression${READ}`,
  `ConditionalExpression${nothing("consequent")} > BinaryExpression.test${FAILED}`,
  `ConditionalExpression${nothing("consequent")} > LogicalExpression.test BinaryExpression${FAILED}`,
  `ConditionalExpression${nothing("alternate")} > BinaryExpression.test${READ}`,
  `ConditionalExpression${nothing("alternate")} > LogicalExpression.test BinaryExpression${READ}`,
].map((selector) => ({ selector, message: SILENT_READ }));
// Limite de texto ou de número escrito na tela, em número ou numa constante dela: ele repetiria o do servidor, e ninguém o
// compararia com o contrato. Quem só repassa o limite recebido (`maxLength={maxLength}`) está certo.
const TYPED_LIMIT = "=/^[A-Z][A-Z0-9_]*$/]";
// Os tetos de @erp/shared que uma tela usa pelo nome.
const TYPED_CEILING = "=/^(?!KITS_MAX$|INT_MAX$)[A-Z][A-Z0-9_]*$/]";
const LIMITS = [
  "Property[key.name='maxLength'] > Literal.value",
  `Property[key.name='maxLength'][value.name${TYPED_LIMIT}`,
  "JSXAttribute[name.name='maxLength'] Literal",
  `JSXAttribute[name.name='maxLength'] Identifier[name${TYPED_LIMIT}`,
  "JSXOpeningElement[name.name='TextInput'] > JSXAttribute[name.name='max'] Literal",
  `JSXAttribute[name.name='max'] Identifier[name${TYPED_CEILING}`,
  // No campo de texto, `max` é o tamanho: o teto de kits ou de inteiro não serve.
  "JSXOpeningElement[name.name='TextInput'] > JSXAttribute[name.name='max'] Identifier[name=/^(KITS_MAX|INT_MAX)$/]",
  `JSXAttribute[name.name='pattern'] TemplateLiteral > Identifier[name${TYPED_LIMIT}`,
  `CallExpression[callee.name='isText'][arguments.1.name${TYPED_LIMIT}`,
  `BinaryExpression[left.property.name='length'][left.object.callee.property.name='trim'][right.name${TYPED_LIMIT}`,
  "VariableDeclarator[id.name=/_MAX$/]",
].map((selector) => ({ selector, message: "O limite vem de textLimits ou de numberLimits, de @erp/shared." }));
// Conta entre dois valores; um texto de um lado faz da expressão uma concatenação.
const ARITHMETIC = "BinaryExpression[operator=/^[-+*/%]$/][left.type!='Literal'][right.type!='Literal']";

export default defineConfig(
  { ignores: ["dist", "coverage", "node_modules", "test-results", "packages/shared/src/api/schema.d.ts"] },
  // Nenhum comentário cala uma regra (ADR 0013): a correção mora no código, não num eslint-disable.
  { linterOptions: { noInlineConfig: true, reportUnusedDisableDirectives: "error" } },
  js.configs.recommended,
  ...tseslint.configs.strict,
  // As mesmas regras do SonarCloud no código de produção: o smell aparece no Fast, não depois do merge.
  // Testes ficam de fora (o Sonar aplica outro conjunto a eles); o CI ainda barra issue nova no PR.
  { ...sonarjs.configs.recommended, files: ["packages/*/src/**/*.{ts,tsx}"] },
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
    files: ["packages/*/src/**/*.{ts,tsx}"],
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
    // `shared/src/reads` repassa o tipo que a tela escolheu, e a regra o confere na tela.
    files: ["packages/*/src/**/*.{ts,tsx}"],
    ignores: ["packages/shared/src/reads/**"],
    plugins: { contract: { rules: { types: contractTypes } } },
    rules: { "contract/types": "error" },
  },
  {
    files: ["packages/*/src/**/*.{ts,tsx}"],
    ignores: ["packages/shared/src/api/**"],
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
    files: ["packages/*/src/**/*.{ts,tsx}"],
    rules: {
      "no-restricted-properties": [
        "error",
        { object: "AbortSignal", property: "any", message: "Use withSignals, de shared/api/signals.ts." },
      ],
    },
  },
  {
    files: [
      "packages/shared/src/commands/**",
      "packages/app/src/loginReturn.ts",
      "packages/app/src/plantPreference.ts",
    ],
    rules: { "no-restricted-globals": "off" },
  },
  {
    // Limites com nome (padrão 10/10, item 8): só 0, 1, -1 e 100 aparecem soltos.
    files: ["packages/*/src/**/*.{ts,tsx}"],
    rules: {
      "@typescript-eslint/no-magic-numbers": [
        "error",
        {
          ignore: [0, 1, -1, 100, "0n", "1n", "-1n", "100n"],
          ignoreArrayIndexes: true,
          ignoreDefaultValues: true,
          ignoreClassFieldInitialValues: true,
          ignoreEnums: true,
          ignoreNumericLiteralTypes: true,
          ignoreReadonlyClassProperties: true,
          ignoreTypeIndexes: true,
        },
      ],
    },
  },
  {
    // Dinheiro e percentual se formatam e se calculam só em @erp/shared (ADR 0008), e a falha de leitura só ali vira lista
    // vazia, junto do aviso.
    files: ["packages/*/src/**/*.{ts,tsx}"],
    ignores: ["packages/shared/src/**"],
    rules: {
      "no-restricted-syntax": [
        "error",
        {
          selector:
            "NewExpression[callee.property.name='NumberFormat'] Property[key.name='style'][value.value=/^(currency|percent)$/]",
          message: "Dinheiro e percentual se formatam com @erp/shared.",
        },
        { selector: `CallExpression[callee.name='BigInt'][arguments.0.name=${MONEY_NAME}]`, message: MONEY_MESSAGE },
        {
          selector: `CallExpression[callee.name='BigInt'][arguments.0.property.name=${MONEY_NAME}]`,
          message: MONEY_MESSAGE,
        },
        { selector: "CallExpression[callee.object.name='Math'][callee.property.name='round']", message: MONEY_MESSAGE },
        // Soma, desconto e conversão de dinheiro: o texto concatenado ("&direct=" + minorUnits(...)) não é conta.
        { selector: `${ARITHMETIC} > CallExpression[callee.name='minorUnits']`, message: MONEY_MESSAGE },
        { selector: `${ARITHMETIC} > Identifier[name=${MONEY_NAME}]`, message: MONEY_MESSAGE },
        { selector: "BinaryExpression[operator=/^[-+*/%]$/] > Identifier[name='WHOLE_BPS']", message: MONEY_MESSAGE },
        { selector: "CallExpression[callee.property.name='toFixed']", message: MONEY_MESSAGE },
        // "R$ " seguido de um valor é dinheiro formatado à mão; o rótulo "Compras (R$)" não é.
        { selector: "BinaryExpression[operator='+'] > Literal[value=/R[$] *$/]", message: MONEY_TEXT },
        { selector: "TemplateElement[value.raw=/R[$] *$/]", message: MONEY_TEXT },
        {
          selector: "MemberExpression[property.name='toLocaleString'] > BinaryExpression:has(Literal[value=100])",
          message: "Percentual se formata com @erp/shared.",
        },
        ...SILENT_READS,
        ...LIMITS,
      ],
    },
  },
  {
    files: ["*.mjs"],
    languageOptions: { globals: { ...globals.node } },
  },
  {
    files: ["tests/**", "e2e/**", "operations/**", "staging/**"],
    languageOptions: { globals: { ...globals.browser, ...globals.node } },
    rules: {
      // Cenários de teste são roteiros lineares: tamanho e ramos acompanham a história contada.
      "max-lines": "off",
      "max-lines-per-function": "off",
      "max-params": "off",
      complexity: "off",
      "@typescript-eslint/no-explicit-any": "off",
    },
  },
);
