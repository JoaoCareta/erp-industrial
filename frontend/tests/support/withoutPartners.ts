import type { Statement } from "../../packages/outsourcing/src/domain/statement";

type Call = (path: string, method?: string, body?: unknown, signal?: AbortSignal) => Promise<unknown>;

export const emptyStatement: Statement = {
  partners: [],
  total: { lots: 0, openLots: 0, pieces: null, kits: null, payable: "0.00" },
};

/** A tela Terceiros sem nenhum terceiro no resumo, para o teste que só trata dos lotes: as outras rotas vão a [api]. */
export const withoutPartners =
  (api: Call): Call =>
  async (path, ...rest) => {
    if (path === "outsourcing/partners") return [];
    return path.startsWith("outsourcing/statement") ? emptyStatement : api(path, ...rest);
  };
