import { useRef, useState } from "react";
import { useRead } from "../../shared/reads/useRead";
import { useApi } from "../../shared/session/PlantSession";
import { costPaths, saveChannel } from "../api";
import { isPartial, type Channel, type WriteChannel } from "../domain/pricing";

/**
 * Canais da unidade com as condições do produto. A leitura só começa quando a tela pede (`requested`).
 * Uma alteração por vez: os botões ficam desabilitados enquanto `busy`.
 */
export function useChannels(productId: string | undefined, requested: boolean) {
  const api = useApi();
  const read = useRead<Channel[]>(api, requested ? costPaths.channels(productId) : null);
  const [busy, setBusy] = useState(false);
  const locked = useRef(false);
  const list = Array.isArray(read.value) ? read.value : null;
  const write: WriteChannel = async (id, patch, productSetting = false) => {
    if (locked.current || !list || (productSetting && productId === undefined)) throw new Error("Canal indisponível");
    locked.current = true;
    setBusy(true);
    try {
      const saved = await saveChannel(api, id, patch, productSetting ? productId : undefined);
      const previous = list.find((c) => c.id === id);
      // A resposta do padrão da unidade não traz as condições do produto: preserva as já exibidas.
      const updated =
        previous && !productSetting ? { ...saved, ref: previous.ref, fixedOverride: previous.fixedOverride } : saved;
      read.setValue(previous ? list.map((c) => (c.id === id ? updated : c)) : [...list, updated]);
    } finally {
      locked.current = false;
      setBusy(false);
    }
  };
  return { read, list, busy, write, partial: list?.some(isPartial) ?? false };
}

export type Channels = ReturnType<typeof useChannels>;
