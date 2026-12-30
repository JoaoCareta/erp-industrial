import { urlPath, type ApiClient } from "@erp/shared/api/http";
import type { SavedPrice } from "@erp/shared/domain/priceInUse";
import { kinds, type Catalog, type Item, type ItemValue, type Kind, type PhotoChange } from "./domain/catalog";
import { currentProduct } from "./domain/legacyCut";
import { toSheet, type EditableSheet, type PublishedSheet, type RouteSector, type Snapshot } from "./domain/sheet";
import type { conversionRequest } from "./domain/conversion";
import type { Reference } from "./domain/materialFile";

export type DraftRef = { id: string; revision: number };

/** Setores da fábrica que são etapa da produção; os administrativos ficam de fora. */
export const loadSectorSteps = (api: ApiClient) => api<RouteSector[]>("route-steps");

export async function loadCatalog(api: ApiClient): Promise<Catalog> {
  const lists = await Promise.all(kinds.map((k) => api<Item[]>(urlPath("catalog", k))));
  return Object.fromEntries(kinds.map((k, i) => [k, lists[i]])) as Catalog;
}

/** Sem `photo`, o servidor preserva a foto salva. */
export function saveItem(api: ApiClient, kind: Kind, id: string, value: ItemValue & { photo?: PhotoChange }) {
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

export function materialCatalogs(api: ApiClient): Promise<[Reference[], Reference[]]> {
  return Promise.all([api<Reference[]>("catalog/material"), api<Reference[]>("catalog/unit")]);
}

export const productVersions = (api: ApiClient, product: string) =>
  api<number[]>(urlPath("products", product, "versions"));

/** A versão vem com o corpo como foi gravado; o corte a laser das antigas chega pelos campos do cliente. */
export const productVersion = async (api: ApiClient, product: string, version: number) =>
  currentProduct(await api<Snapshot>(urlPath("products", product, "versions", version)));

/** Cria o rascunho ou grava nova revisão dele. A revisão evita sobrescrever edição concorrente. */
export function saveDraft(api: ApiClient, product: string, draft: DraftRef | null, editor: EditableSheet) {
  const sheet = toSheet(editor);
  return draft
    ? api<DraftRef>(urlPath("products", product, "drafts", draft.id), "PUT", { revision: draft.revision, sheet })
    : api<DraftRef>(urlPath("products", product, "drafts"), "POST", sheet);
}

/** O calculado do produto da versão publicada, o mesmo que o rascunho mostrava, das fichas das peças congeladas. */
export const versionPreviewPath = (product: string, version: number) =>
  urlPath("products", product, "versions", version, "preview");

/** O calculado do produto do rascunho salvo: materiais e minutos por etapa (composição, 4.8). */
export const draftPreviewPath = (product: string, draft: string) =>
  urlPath("products", product, "drafts", draft, "preview");

/** O rascunho em aberto mais recente de uma ficha ([S]), gravado no servidor, e quando foi gravado. */
type OpenDraft<S> = { draft: (DraftRef & { sheet: S }) | null; savedAt: string | null };

/** Rascunho em aberto do produto: sobrevive a recarregar a página. */
export const openDraft = (api: ApiClient, product: string) =>
  api<OpenDraft<PublishedSheet>>(urlPath("products", product, "draft"));

export const removeDraft = (api: ApiClient, product: string, draft: DraftRef) =>
  api(urlPath("products", product, "drafts", draft.id) + "?revision=" + draft.revision, "DELETE");

/** Publica o rascunho e devolve o número da versão publicada. */
export const publishDraft = (api: ApiClient, product: string, draft: DraftRef) =>
  api<number>(urlPath("products", product, "drafts", draft.id, "publication"), "POST", { revision: draft.revision });

/** Produto cuja última versão ([version]) congela uma ficha diferente da atual da peça ([partVersion]) (composição, 4.5). */
export type OutdatedProduct = { productId: string; code: string; name: string; version: number; partVersion: number };

export const outdatedProductsPath = (part: string) => urlPath("parts", part, "outdated-products");

/** Publica de novo a ficha da última versão do produto, com a ficha publicada de hoje de cada peça. */
export const republishProduct = (api: ApiClient, product: OutdatedProduct) =>
  api<number>(urlPath("products", product.productId, "versions", product.version, "republication"), "POST");

/** A proposta da conversão do produto no formato antigo para as fichas das peças, lida e enviada (composição, 4.7). */
export const conversionPath = (product: string) => urlPath("products", product, "conversion");

/** Cria o rascunho da ficha de cada peça e o do produto; nada é publicado. */
export const convertProduct = (api: ApiClient, product: string, request: ReturnType<typeof conversionRequest>) =>
  api<{ productDraft: string; partDrafts: Record<string, string> }>(conversionPath(product), "POST", request);

/** O custo calculado da última versão publicada do item, pela média ponderada. */
export const itemCostPath = (item: string) => urlPath("costs", "items", item) + "?method=average";

/** Cadastro com ficha própria que não é produto: o produto intermediário e a peça, com as mesmas rotas de rascunho e versões. */
export type SheetOwner = "intermediate-products" | "parts";

/** Exclui a versão publicada da ficha, só para administrador; as OS criadas com ela continuam (ADR 0020). */
export async function removeVersion(
  api: ApiClient,
  owner: SheetOwner | "products",
  id: string,
  version: number,
): Promise<void> {
  await api(urlPath(owner, id, "versions", version), "DELETE");
}

export const itemVersionsPath = (owner: SheetOwner, id: string) => urlPath(owner, id, "versions");

/** As rotas da ficha do cadastro [owner]: versões publicadas, rascunho em aberto, gravação e publicação do rascunho. */
export const itemSheetApi = (api: ApiClient, owner: SheetOwner) => ({
  versions: (id: string) => api<number[]>(itemVersionsPath(owner, id)),
  version: <V>(id: string, version: number) => api<V>(urlPath(owner, id, "versions", version)),
  openDraft: <S>(id: string) => api<OpenDraft<S>>(urlPath(owner, id, "draft")),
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
