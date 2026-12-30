import { globSync, readFileSync } from "node:fs";
import { resolve } from "node:path";
import { expect, test } from "vitest";
import type { AccessModule } from "../packages/access/src/domain/administration";
import {
  historyLabel,
  historyReason,
  historyResult,
  historyTarget,
  type HistoryNames,
} from "../packages/access/src/domain/history";

const root = resolve(__dirname, "../..");

/**
 * Chaves que o servidor grava em `access_audit.action`: as do Acesso, as das correções (`Correction`, em Authorization.kt) e as
 * de todo enum que implementa `AuditedOperation`. O do contexto novo entra sozinho.
 */
function auditedActions() {
  const access = [
    "platform/access/src/main/kotlin/erp/access/domain/AuditAction.kt",
    "platform/access-api/src/main/kotlin/erp/access/api/Authorization.kt",
  ].map((file) => readFileSync(resolve(root, file), "utf8"));
  const contexts = globSync("{erp,platform}/*/src/main/**/*.kt", { cwd: root })
    .map((file) => readFileSync(resolve(root, file), "utf8"))
    .filter((kotlin) => /\benum class \w+\([^)]*\)\s*:[^{]*\bAuditedOperation\b/.test(kotlin));
  return [...access, ...contexts].flatMap((kotlin) =>
    [...kotlin.matchAll(/^\s+[A-Z_]+\("([a-z-]+(?:\.[a-z-]+)+)"\)[,;]?\r?$/gm)].map((m) => m[1]),
  );
}

/** As chaves dos contextos de hoje: se a busca vier curta, a que faltar aparece aqui. Chave nova não precisa entrar. */
const CONTEXT_ACTIONS = [
  "production.release",
  "production.close",
  "production.report.reverse",
  "production.report.worked",
  "production.recount",
  "production.recount.replace",
  "production.recount.resolve",
  "production.finished.loss",
  "planning.separation.cancel",
  "stock.adjust",
  "stock.reverse",
  "stock.opening-cost.change",
  "purchasing.reverse",
  "purchasing.price.change",
  "sales.cancel",
  "costs.channel.change",
  "costs.listing.change",
  "costs.stage-rate.change",
  "costs.base-price.change",
  "engineering.catalog.remove",
  "engineering.sheet.remove",
  "productivity.maintenance.reverse",
];

test("toda ação gravada no histórico de acessos tem rótulo legível, sem repetir", () => {
  const actions = auditedActions();
  expect(actions).toContain("account.password.reset");
  expect(actions).toContain("costs.estimate.correct");
  expect(actions).toContain("engineering.catalog.remove");
  expect(CONTEXT_ACTIONS.filter((key) => !actions.includes(key))).toEqual([]);
  const labels = actions.map((action) => historyLabel(action, []));
  expect(actions.filter((action, i) => !labels[i] || labels[i] === action)).toEqual([]);
  expect(new Set(labels).size).toBe(labels.length);
  // Observação da R2A: o que aconteceu fica no pretérito ("Liberou OS", "Estornou apontamento"), nunca no infinitivo.
  expect(labels.filter((label) => !/^\p{L}+(ou|eu|iu)(?!\p{L})/u.test(label))).toEqual([]);
});

test("rótulo do histórico: próprio, do catálogo de permissões ou da ação antiga", () => {
  const modules: AccessModule[] = [
    {
      id: "kanban",
      name: "Kanban",
      bySector: true,
      actions: [{ key: "board.open", label: "Consultar", bySector: true, requires: [] }],
      fields: [{ key: "board.data.costs", label: "Custo", bySector: true, requires: ["board.open"] }],
    },
  ];
  expect(historyLabel("account.create", modules)).toBe("Cadastrou usuário");
  expect(historyLabel("board.open", modules)).toBe("Kanban · Consultar");
  expect(historyLabel("board.data.costs", modules)).toBe("Kanban · Custo");
  // Terceiro dia, Q1-10: o guard da unidade grava a chave do módulo, que não é permissão.
  expect(historyLabel("kanban", modules)).toBe("Tentou acessar o módulo Kanban inteiro");
  expect(historyLabel("production.release", modules)).toBe("Liberou OS");
  expect(historyLabel("production.close", modules)).toBe("Encerrou OS");
  expect(historyLabel("production.report.reverse", modules)).toBe("Estornou apontamento");
  expect(historyLabel("production.report.worked", modules)).toBe("Corrigiu tempo do apontamento");
  expect(historyLabel("production.report.worked", modules, "denied")).toBe("Corrigir tempo do apontamento");
  // A tentativa negada de uma ação antiga diz o que a pessoa tentou fazer.
  expect(historyLabel("production.release", modules, "denied")).toBe("Liberar OS");
  expect(historyLabel("account.create", modules, "denied")).toBe("Cadastrou usuário");
  expect(historyLabel("x.y", modules)).toBe("x.y");
});

/**
 * Terceiro dia, T1-18: a correção da conferência diz a OS e de quanto para quanto, sem os ids da OS e da conferência,
 * como "Corrigiu conferência · OS-0001 · 12 → 0 unidades"; a recontagem refeita e a conciliação também. O registro antigo,
 * gravado com "kits", aparece com a palavra de hoje.
 */
test("a correção da conferência de kits diz a OS e de quanto para quanto", () => {
  const names: HistoryNames = { plant: "eduk", cited: {}, teams: [], profiles: [], sectors: [], modules: [] };
  const order = "0b6f8d1e-6f1a-4c7e-9a52-3c1d2e4f5a6b";
  const receipt = "7c9e6679-7425-40de-944b-e07fc1f90ae7";
  const target = (change: string) =>
    historyTarget(`eduk/${order}/${receipt}/OS 1/${change}`, names, "production.recount");
  expect(
    ["production.recount", "production.recount.replace", "production.recount.resolve"].map((a) => historyLabel(a, [])),
  ).toEqual(["Corrigiu conferência", "Substituiu recontagem", "Conciliou divergência"]);
  expect(target("12->0 kits")).toBe("OS-0001 · 12 → 0 unidades");
  expect(target("12->1 kits")).toBe("OS-0001 · 12 → 1 unidade");
  expect(target("12->0 unidades")).toBe("OS-0001 · 12 → 0 unidades");
  expect(target("12->1 unidades")).toBe("OS-0001 · 12 → 1 unidade");
});

/** A1: a perda depois do roteiro diz a OS pelo número e a unidade no singular. */
test("a perda depois do roteiro diz a OS e quantas unidades", () => {
  const names: HistoryNames = { plant: "eduk", cited: {}, teams: [], profiles: [], sectors: [], modules: [] };
  expect(historyLabel("production.finished.loss", [])).toBe("Apontou perda depois do roteiro");
  expect(historyReason("OS 7: perda de 1 unidades depois do roteiro", names)).toBe(
    "OS-0007: perda de 1 unidade depois do roteiro",
  );
  expect(historyReason("OS 7: perda de 3 unidades depois do roteiro", names)).toBe(
    "OS-0007: perda de 3 unidades depois do roteiro",
  );
});

/** ADR 0055: o ajuste diz o item, a etapa e de quanto para quanto, com vírgula; o alvo só tem ids. */
test("o ajuste do estoque diz o item e de quanto para quanto", () => {
  const names: HistoryNames = { plant: "eduk", cited: {}, teams: [], profiles: [], sectors: [], modules: [] };
  expect(historyLabel("stock.adjust", [])).toBe("Ajustou o estoque");
  expect(historyLabel("stock.adjust", [], "denied")).toBe("Ajustar o estoque");
  expect(historyTarget("eduk/0b6f8d1e-6f1a-4c7e-9a52-3c1d2e4f5a6b", names, "stock.adjust")).toBe("—");
  const reason = (text: string) => historyReason(text, names, "stock.adjust");
  expect(reason("Lateral · Pronta: de 40 para 25 peças")).toBe("Lateral · Pronta: de 40 para 25 peças");
  expect(reason("Chapa de MDF: de -12.5 PL para 30 PL")).toBe("Chapa de MDF: de -12,5 PL para 30 PL");
});

test("resultado do histórico soma as negativas repetidas", () => {
  expect(historyResult("allowed", 1)).toBe("Permitido");
  expect(historyResult("allowed", 3)).toBe("Permitido");
  expect(historyResult("denied", 1)).toBe("Negado");
  expect(historyResult("denied", 12)).toBe("Negado (12 vezes)");
});

/** Varredura V12: o alvo e o motivo do histórico mostram nomes, palavras em português e números com vírgula. */
test("alvo e motivo do histórico com nomes no lugar dos ids", () => {
  const person = "1433ce95-2b48-43dd-849f-b083b9b135ef";
  const profile = "50103867-f029-11f1-8000-000000000001";
  const known: HistoryNames = {
    plant: "eduk",
    cited: { [person]: "Maria" },
    teams: [{ id: "t1", name: "Pintura das placas" }],
    profiles: [{ id: profile, name: "Produção" }],
    sectors: [{ id: "b-setor-limpeza", name: "B Setor Limpeza" }],
    modules: [
      {
        id: "stock",
        name: "Estoque",
        bySector: false,
        actions: [{ key: "stock.open", label: "Consultar", bySector: false, requires: [] }],
        fields: [],
      },
    ],
  };
  expect(historyTarget(`eduk/${person}`, known)).toBe("Maria");
  expect(historyTarget("eduk/b-setor-limpeza", known)).toBe("B Setor Limpeza");
  expect(historyTarget(`eduk/${person}/stock.open/*`, known)).toBe("Maria · Estoque · Consultar · toda a unidade");
  // Dia na fábrica, R1-03: a regra do perfil por setor vale nos setores das equipes da pessoa, não na unidade inteira.
  expect(historyTarget(`eduk/${profile}/stock.open/@teams`, known)).toBe(
    "Produção · Estoque · Consultar · só nos setores das equipes da pessoa",
  );
  expect(historyTarget(`eduk/${person}/stock.open/b-setor-limpeza`, known)).toBe(
    "Maria · Estoque · Consultar · B Setor Limpeza",
  );
  expect(historyTarget("eduk/t1", known)).toBe("Pintura das placas");
  expect(historyTarget("login-ana", known)).toBe("login-ana");
  // Varredura (A07): o id que o Acesso não sabe nomear (material, produto, OS) não aparece; o motivo traz o nome.
  expect(historyTarget("eduk/00000000-0000-0000-0000-00000000dead", known)).toBe("—");
  expect(historyTarget(`eduk/${person}/00000000-0000-0000-0000-00000000dead`, known)).toBe("Maria");
  expect(historyReason("Placa de MDF: sem preço -> 2.00", known)).toBe("Placa de MDF: sem preço → 2,00");
  expect(historyReason("productionStep=true;cutting=false;parameters=Tempo:time,Filme:material", known)).toBe(
    "Etapa da produção: sim · Corte a laser: não · Parâmetros: Tempo (Tempo), Filme (Material)",
  );
  expect(historyReason("productionStep=false;cutting=true;parameters=", known)).toBe(
    "Etapa da produção: não · Corte a laser: sim · Parâmetros: nenhum",
  );
  expect(historyReason(`- → ${profile}`, known)).toBe("sem perfil → Produção");
  expect(historyReason("allow → inherit", known)).toBe("permitido → herdado");
  expect(historyReason("sem preço -> 2.00", known)).toBe("sem preço → 2,00");
  expect(historyReason("-1234.5 -> 10", known)).toBe("-1234,5 → 10");
  expect(historyReason("Novo turno", known)).toBe("Novo turno");
  expect(historyReason("OS 12: retrabalho", known)).toBe("OS-0012: retrabalho");
});

/** Revalidação da V12: quantidade sem zeros sobrando, data civil, OS pelo número, seta e o cadastro excluído em palavras. */
test("o histórico mostra quantidade, data, OS e cadastro como o resto da tela", () => {
  const names: HistoryNames = { plant: "eduk", cited: {}, teams: [], profiles: [], sectors: [], modules: [] };
  const product = "00000000-0000-0000-0000-00000000dead";
  expect(historyReason("5.000000 de RB-Madeireira", names)).toBe("5 de RB-Madeireira");
  expect(historyReason("2.500000 de RB-Madeireira", names)).toBe("2,5 de RB-Madeireira");
  expect(historyReason("Placa: 35.90 -> 36.10", names)).toBe("Placa: 35,90 → 36,10");
  expect(historyReason("2 kits em 2026-12-11", names)).toBe("2 unidades em 11/12/2026");
  // Revalidação R2AN02: uma unidade no singular, na venda e na separação canceladas; o registro antigo diz "kits".
  expect(historyReason("1 kits em 2026-12-11", names)).toBe("1 unidade em 11/12/2026");
  expect(historyReason("1 kits", names)).toBe("1 unidade");
  expect(historyReason("11 kits", names)).toBe("11 unidades");
  expect(historyReason("1 unidades em 2026-12-11", names)).toBe("1 unidade em 11/12/2026");
  expect(historyReason("11 unidades", names)).toBe("11 unidades");
  expect(historyReason("OS 10", names)).toBe("OS-0010");
  expect(historyReason("OS 8: RC-Fim do lote de placas", names)).toBe("OS-0008: RC-Fim do lote de placas");
  expect(historyTarget(`eduk/${product}/5->6`, names)).toBe("5 → 6");
  expect(historyTarget(`eduk/${product}/RB-Kit Teste/5->6`, names)).toBe("RB-Kit Teste · 5 → 6");
  // Revalidação R2AN01: o "/" e o "%" do nome vêm codificados no alvo, e o nome sai inteiro.
  expect(historyTarget(`eduk/${product}/R2A Kit 1%2F2/5->6`, names)).toBe("R2A Kit 1/2 · 5 → 6");
  expect(historyTarget(`eduk/${product}/Kit 10%25 %252F/5->6`, names)).toBe("Kit 10% %2F · 5 → 6");
  expect(historyTarget(`eduk/${product}/1.500000->2.25`, names)).toBe("1,5 → 2,25");
  expect(historyTarget(`eduk/catalog/material/${product}`, names)).toBe("Material");
  expect(historyTarget(`eduk/catalog/part/${product}`, names)).toBe("Peça");
});

/** Dia na fábrica, A1-46: a correção da estimativa diz a OS e os valores em reais; a taxa do canal não vira "preço de referência". */
test("a correção da estimativa diz a OS e os valores em reais, e a alteração no canal diz preço ou taxa", () => {
  const names: HistoryNames = { plant: "eduk", cited: {}, teams: [], profiles: [], sectors: [], modules: [] };
  const order = "00000000-0000-0000-0000-00000000dead";
  const estimate = "costs.estimate.correct";
  expect(historyTarget(`eduk/${order}/OS 5/48.2->0`, names, estimate)).toBe("OS-0005 · R$ 48,20 → R$ 0,00");
  // O registro antigo, sem a OS, também mostra os valores em reais.
  expect(historyTarget(`eduk/${order}/0->42.35`, names, estimate)).toBe("R$ 0,00 → R$ 42,35");
  expect(historyTarget(`eduk/${order}/5->6`, names)).toBe("5 → 6");
  expect(historyLabel("costs.listing.change", [])).toBe("Alterou preço ou taxa do produto no canal");
  expect(historyReason("product=Kit Casinha;channel=Marketplace;fixedOverride=300", names)).toBe(
    "Produto: Kit Casinha · Canal: Marketplace · Taxa fixa específica: R$ 3,00",
  );
});

/** Revalidação da V12: o perfil e o setor excluídos vêm nomeados pelo servidor; o que existe vale pelo diretório. */
test("o histórico nomeia o perfil e o setor já excluídos pelo que o servidor manda", () => {
  const gone = "cf18840e-de1b-424e-976e-8ee66447bce8";
  const names: HistoryNames = {
    plant: "eduk",
    cited: { [gone]: "RA Perfil Temp", "ra-setor-lista-2": "RA Setor Lista 2", corte: "Corte antigo" },
    teams: [],
    profiles: [],
    sectors: [{ id: "corte", name: "Corte" }],
    modules: [],
  };
  expect(historyReason(`- → ${gone}`, names)).toBe("sem perfil → RA Perfil Temp");
  expect(historyTarget(`eduk/${gone}`, names)).toBe("RA Perfil Temp");
  expect(historyTarget("eduk/ra-setor-lista-2", names)).toBe("RA Setor Lista 2");
  expect(historyTarget("eduk/corte", names)).toBe("Corte");
});

/** Dia na fábrica A1-20: "Alterou usuário" diz o que mudou na ficha, com as equipes e o perfil pelo nome. */
test("o histórico diz o que mudou na ficha da pessoa", () => {
  const profile = "50103867-f029-11f1-8000-000000000001";
  const names: HistoryNames = {
    plant: "eduk",
    cited: {},
    teams: [
      { id: "t1", name: "Pintura" },
      { id: "t2", name: "Corte" },
    ],
    profiles: [{ id: profile, name: "Produção" }],
    sectors: [],
    modules: [],
  };
  expect(historyReason("login=julia → julia.costa;email= → julia.costa@x.example", names)).toBe(
    "Login: julia → julia.costa · E-mail: (vazio) → julia.costa@x.example",
  );
  expect(historyReason(`teams=t1 → t1,t2;profile=- → ${profile};administrator=false → true`, names)).toBe(
    "Equipes: Pintura → Pintura, Corte · Perfil: sem perfil → Produção · Tipo de acesso: Personalizado → Administrador",
  );
  expect(historyReason("teams=t2 → ;administrator=true → false", names)).toBe(
    "Equipes: Corte → (vazio) · Tipo de acesso: Administrador → Personalizado",
  );
  // O servidor codifica o "%" e o ";" do texto, que separa os campos; a tela os devolve.
  expect(historyReason("name=Ana %3B Bia 100%25 → Ana", names)).toBe("Nome: Ana ; Bia 100% → Ana");
});

/** Revalidação da V12: canal, condição do produto, preço base, R$/hora e estornos chegam legíveis, com R$ e % da tela. */
test("o histórico mostra as alterações de Custos em campos e os estornos pelo nome", () => {
  const names: HistoryNames = { plant: "eduk", cited: {}, teams: [], profiles: [], sectors: [], modules: [] };
  expect(historyReason("channel=Loja;active=true;commission=1234;payment=355;tax=", names)).toBe(
    "Canal: Loja · Habilitado: sim · Comissão: 12,34% · Meio de pagamento: 3,55% · Imposto: em branco",
  );
  expect(historyReason("channel=Loja;name=Loja Centro;fixed=355", names)).toBe(
    "Canal: Loja · Nome: Loja Centro · Taxa fixa: R$\u00a03,55",
  );
  expect(historyReason("product=Kit Vila;channel=Shopee;ref=2990;fixedOverride=", names)).toBe(
    "Produto: Kit Vila · Canal: Shopee · Preço de referência: R$\u00a029,90 · Taxa fixa específica: em branco",
  );
  expect(historyReason("product=Kit Vila;price=2990", names)).toBe("Produto: Kit Vila · Preço base: R$\u00a029,90");
  expect(historyReason("B-Secagem: 30.00 · Corte: 10.50", names)).toBe("B-Secagem: 30,00 · Corte: 10,50");
  expect(historyReason("Estorno do movimento de Placa de MDF: -10.000000", names)).toBe(
    "Estorno do movimento de Placa de MDF: -10",
  );
  expect(historyReason("Estorno do apontamento de 4 em Corte na OS 12", names)).toBe(
    "Estorno do apontamento de 4 em Corte na OS-0012",
  );
});

/** Terceiro dia, T1-15: o preço base e o preço no canal dizem o anterior; o estorno da compra, a data e o valor dela. */
test("o preço base e o preço no canal dizem o valor anterior, e o estorno da compra diz a data e o valor", () => {
  const names: HistoryNames = { plant: "eduk", cited: {}, teams: [], profiles: [], sectors: [], modules: [] };
  expect(historyReason("product=Kit Casinha;price=100000000000 → ", names)).toBe(
    "Produto: Kit Casinha · Preço base: R$ 1.000.000.000,00 → em branco",
  );
  expect(historyReason("product=Kit Casinha;channel=Loja;ref= → 19990;fixedOverride=300 → ", names)).toBe(
    "Produto: Kit Casinha · Canal: Loja · Preço de referência: A configurar → R$ 199,90 · Taxa fixa específica: R$ 3,00 → em branco",
  );
  expect(
    historyReason("1000 PL de Madeireira Paraná Ltda, compra de 2026-12-12: 40200.00", names, "purchasing.reverse"),
  ).toBe("1000 PL de Madeireira Paraná Ltda, compra de 12/12/2026: R$ 40.200,00");
});

/** Dia na fábrica, R1-10: o estorno da compra, o cancelamento da venda, o preço e a equipe dizem o que foi mexido. */
test("o histórico diz o material, o produto, o canal, o preço em reais e o que mudou na equipe", () => {
  const maria = "1433ce95-2b48-43dd-849f-b083b9b135ef";
  const ana = "2433ce95-2b48-43dd-849f-b083b9b135ef";
  const names: HistoryNames = {
    plant: "eduk",
    cited: { [maria]: "Maria", [ana]: "Ana" },
    teams: [],
    profiles: [],
    sectors: [
      { id: "pintura", name: "Pintura" },
      { id: "lixamento", name: "Lixamento" },
    ],
    modules: [],
  };
  const id = "00000000-0000-0000-0000-00000000dead";
  expect(historyTarget(`eduk/${id}/Placa MDF 3 mm crua`, names, "purchasing.reverse")).toBe("Placa MDF 3 mm crua");
  expect(historyReason("1000.000000 PL de Madeireira Paraná Ltda", names, "purchasing.reverse")).toBe(
    "1000 PL de Madeireira Paraná Ltda",
  );
  expect(historyReason("Estorno do movimento de Placa MDF 3 mm crua: -1000.000000 PL", names)).toBe(
    "Estorno do movimento de Placa MDF 3 mm crua: -1000 PL",
  );
  expect(historyTarget(`eduk/${id}/Quebra-cabeça Mapa do Brasil/Loja própria`, names, "sales.cancel")).toBe(
    "Quebra-cabeça Mapa do Brasil · Loja própria",
  );
  expect(historyReason("Lixa grão 120: 1.20 -> 1.00", names, "purchasing.price.change")).toBe(
    "Lixa grão 120: R$ 1,20 → R$ 1,00",
  );
  expect(historyReason("Placa: 1: sem preço -> 2.00", names, "purchasing.price.change")).toBe(
    "Placa: 1: sem preço → R$ 2,00",
  );
  expect(historyReason("sector=pintura → lixamento", names, "team.update")).toBe("Setor: Pintura → Lixamento");
  expect(historyReason(`name=Pintura de apoio → Apoio;members=${maria} → ${ana},${maria}`, names)).toBe(
    "Nome: Pintura de apoio → Apoio · Integrantes: Maria → Ana, Maria",
  );
  expect(historyReason(`members= → ${maria}`, names)).toBe("Integrantes: (vazio) → Maria");
});

/** Terceiro dia, T1-05: os integrantes saem em ordem de nome, como no cartão da equipe, e não na dos ids. */
test("o histórico lista os integrantes em ordem de nome", () => {
  const [sergio, alvaro, rafael] = ["1", "2", "3"].map((n) => n + "433ce95-2b48-43dd-849f-b083b9b135ef");
  const cited = { [sergio]: "Sérgio Alves", [alvaro]: "Álvaro Lima", [rafael]: "Rafael Souza" };
  const names: HistoryNames = { plant: "eduk", cited, teams: [], profiles: [], sectors: [], modules: [] };
  expect(historyReason(`members= → ${sergio},${rafael}`, names)).toBe(
    "Integrantes: (vazio) → Rafael Souza, Sérgio Alves",
  );
  expect(historyReason(`members=${sergio} → ${sergio},${alvaro},${rafael}`, names)).toBe(
    "Integrantes: Sérgio Alves → Álvaro Lima, Rafael Souza, Sérgio Alves",
  );
});
