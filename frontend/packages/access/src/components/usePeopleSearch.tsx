import React, { useState } from "react";
import { byName, useDebounced, usePagedRead } from "@erp/shared/reads/usePagedRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { administrationPaths } from "../api";
import type { PersonEntry } from "../domain/administration";

/** O limite da busca no servidor (`Search.MAX`). */
const SEARCH_MAX = 100;
const TOO_LONG = `Busque com até ${SEARCH_MAX} caracteres.`;

/**
 * A busca de pessoas ("Buscar pessoa", "Buscar integrante"), paginada por nome. Acima do limite do servidor, a tela recusa
 * com o motivo dele e o campo marcado (`refusal`), sem enviar o pedido nem dizer que ninguém foi encontrado (terceiro dia,
 * T1-04); conta também a busca ainda à espera dos 300 ms, para que ela nunca saia.
 */
export function usePeopleSearch(refreshKey = 0) {
  const [search, setSearch] = useState("");
  const query = useDebounced(search);
  const tooLong = [search, query].some((text) => text.trim().length > SEARCH_MAX);
  const list = usePagedRead<PersonEntry>(
    useApi(),
    tooLong ? null : administrationPaths.people(query),
    refreshKey,
    byName,
  );
  const refused = tooLong ? { items: [], refusal: TOO_LONG, nav: <p role="alert">{TOO_LONG}</p> } : {};
  return { search, setSearch, list: { ...list, ...refused } };
}
