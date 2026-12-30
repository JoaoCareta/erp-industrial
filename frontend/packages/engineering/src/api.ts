import { urlPath, type ApiClient } from "@erp/shared/api/http";
import type { components } from "@erp/shared/api/schema";
import type { SavedPrice } from "@erp/shared/domain/priceInUse";
import { kinds, type Catalog, type Item, type ItemSubmission, type Kind } from "./domain/catalog";
import type { RouteSector } from "./domain/sheet";
import type { conversionRequest } from "./domain/conversion";

type Schemas = components["schemas"];
export type DraftRef = Pick<Schemas["Draft"], "id" | "revision">;

/** Setores da fábrica que são etapa da produção; os administrativos ficam de fora. */
export const loadSectorSteps = (api: ApiClient) => api<RouteSector[]>("route-steps");

export async function loadCatalog(api: ApiClient): Promise<Catalog> {
  const lists = await Promise.all(kinds.map((k) => api<Item[]>(urlPath("catalog", k))));
  return Object.fromEntries(kinds.map((k, i) => [k, lists[i]])) as Catalog;
}

/** Sem `photo`, o servidor preserva a foto salva. */
export function saveItem(api: ApiClient, kind: Kind, id: string, value: ItemSubmission) {
  return id
    ? api<Item>(urlPath("catalog", kind, id), "PUT", value)
    : api<Item>(urlPath("catalog", kind), "POST", value);
}

/** Exclusão definitiva, só para administrador; cadastro em uso volta 409 com a orientação de desativar. */
export async function removeItem(api: ApiClient, kind: Kind, id: string): Promise<void> {
  await api(urlPath("catalog", kind, id), "DELETE");
}

export const itemPhotoPath = (kind: Kind, id: string) => urlPath("catalog", kind, id, "photo");

/**
 * O preço por unidade da matéria-prima (`12.5`), na unidade do cadastro salvo, vale para a fábrica em uso e é gravado em
 * Compras.
 */
export const saveMaterialPrice = (api: ApiClient, { id, value }: Item, unitPrice: string) =>
  api<SavedPrice>(urlPath("purchases", "prices", id), "PUT", { unitId: value.unitId, unitPrice });

/** O resumo de Compras da matéria-prima, que traz o preço em uso para o campo de preço do cadastro. */
export const materialPricePath = (materialId: string) => "purchases/summary?" + new URLSearchParams({ materialId });

export function materialCatalogs(api: ApiClient): Promise<[Item[], Item[]]> {
  return Promise.all([api<Item[]>("catalog/material"), api<Item[]>("catalog/unit")]);
}

/** O calculado do produto da versão publicada, o mesmo que o rascunho mostrava, das fichas das peças congeladas. */
export const versionPreviewPath = (product: string, version: number) =>
  urlPath("products", product, "versions", version, "preview");

/** O calculado do produto do rascunho salvo: materiais e minutos por etapa. */
export const draftPreviewPath = (product: string, draft: string) =>
  urlPath("products", product, "drafts", draft, "preview");

/** Produto cuja última versão ([version]) congela uma ficha diferente da atual da peça ([partVersion]). */
export type OutdatedProduct = Schemas["OutdatedProduct"];

export const outdatedProductsPath = (part: string) => urlPath("parts", part, "outdated-products");

/** Publica de novo a ficha da última versão do produto, com a ficha publicada de hoje de cada peça. */
export const republishProduct = (api: ApiClient, product: OutdatedProduct) =>
  api<number>(urlPath("products", product.productId, "versions", product.version, "republication"), "POST");

/** A proposta da conversão do produto no formato antigo para as fichas das peças, lida e enviada. */
export const conversionPath = (product: string) => urlPath("products", product, "conversion");

/** Cria o rascunho da ficha de cada peça e o do produto; nada é publicado. */
export const convertProduct = (api: ApiClient, product: string, request: ReturnType<typeof conversionRequest>) =>
  api(conversionPath(product), "POST", request);

/** O custo calculado da última versão publicada do item, pela média ponderada. */
export const itemCostPath = (item: string) => urlPath("costs", "items", item) + "?method=average";

/**
 * Cadastro com ficha própria: o produto (ou kit), o produto intermediário e a peça, com as mesmas rotas de rascunho e
 * versões.
 */
export type SheetOwner = "products" | "intermediate-products" | "parts";

/** Exclui a versão publicada da ficha, só para administrador; as OS criadas com ela continuam (ADR 0020). */
export async function removeVersion(api: ApiClient, owner: SheetOwner, id: string, version: number): Promise<void> {
  await api(urlPath(owner, id, "versions", version), "DELETE");
}

export const itemVersionsPath = (owner: SheetOwner, id: string) => urlPath(owner, id, "versions");
const versionPath = (owner: SheetOwner, id: string, version: number) => urlPath(owner, id, "versions", version);

/** Como cada cadastro lê a versão publicada e o rascunho em aberto mais recente, com o tipo dele no contrato. */
export const productReads = {
  version: (api: ApiClient, id: string, version: number) =>
    api<Schemas["Publication"]>(versionPath("products", id, version)),
  openDraft: (api: ApiClient, id: string) => api<Schemas["OpenDraft"]>(urlPath("products", id, "draft")),
};
export const intermediateProductReads = {
  version: (api: ApiClient, id: string, version: number) =>
    api<Schemas["IntermediateProductPublication"]>(versionPath("intermediate-products", id, version)),
  openDraft: (api: ApiClient, id: string) =>
    api<Schemas["OpenIntermediateProductDraft"]>(urlPath("intermediate-products", id, "draft")),
};
export const partReads = {
  version: (api: ApiClient, id: string, version: number) =>
    api<Schemas["PartPublication"]>(versionPath("parts", id, version)),
  openDraft: (api: ApiClient, id: string) => api<Schemas["OpenPartDraft"]>(urlPath("parts", id, "draft")),
};

/** As rotas comuns às fichas, do cadastro [owner]: números das versões, gravação e publicação do rascunho. */
export const itemSheetApi = (api: ApiClient, owner: SheetOwner) => ({
  versions: (id: string) => api<number[]>(itemVersionsPath(owner, id)),
  /** Cria o rascunho ou grava nova revisão dele; [sheet] já é o pedido do contrato. */
  saveDraft: (id: string, draft: DraftRef | null, sheet: unknown) =>
    draft
      ? api<DraftRef>(urlPath(owner, id, "drafts", draft.id), "PUT", { revision: draft.revision, sheet })
      : api<DraftRef>(urlPath(owner, id, "drafts"), "POST", sheet),
  removeDraft: (id: string, draft: DraftRef) =>
    api(urlPath(owner, id, "drafts", draft.id) + "?revision=" + draft.revision, "DELETE"),
  /** Publica o rascunho e devolve o número da versão publicada. */
  publishDraft: (id: string, draft: DraftRef) =>
    api<number>(urlPath(owner, id, "drafts", draft.id, "publication"), "POST", { revision: draft.revision }),
});
