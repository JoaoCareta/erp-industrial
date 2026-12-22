import { useEffect, useEffectEvent, useLayoutEffect, useRef, useState } from "react";
import { moneyValue } from "@erp/shared/format/money";
import { useApi } from "@erp/shared/session/PlantSession";
import { formText } from "@erp/shared/ui/forms";
import { simulate, type CostedProduct, type Quote } from "../api";
import { costInputsRefusals, type CostInputs, type InputRefusals } from "../domain/pricing";
import { focusFirst } from "./focusFirst";

/** O custo calculado e os parâmetros que o geraram, reaproveitados na sugestão de preço por margem. */
export type Costing = { quote: Quote; inputs: CostInputs };

function inputsOf(form: HTMLFormElement, stages: string[]): CostInputs {
  const data = new FormData(form);
  return {
    method: formText(data, "method"),
    external: moneyValue(formText(data, "external")),
    stages: stages.map((name, i) => ({ name, rate: moneyValue(formText(data, "r" + i)) })),
  };
}

type Options = {
  product: CostedProduct;
  onCost: (value: Costing | null) => void;
  /** As etapas do produto, na ordem dos campos `r{i}`. */
  names: string[];
  /** O R$/hora da fábrica: outra leitura refaz a conta. */
  rates: Record<string, string>;
};

/** Espera a digitação parar antes de refazer a conta. */
const SETTLE_MS = 500;

/**
 * Calcula sozinho ao abrir e a cada mudança com tudo preenchido; "Calcular custo" calcula na hora e diz o que falta. Só a
 * resposta do último envio vale, e nada aqui é gravado.
 */
export function useSimulation({ product, onCost, names, rates }: Options) {
  const api = useApi();
  const form = useRef<HTMLFormElement>(null);
  const timer = useRef(0);
  const sent = useRef(0);
  const [working, setWorking] = useState(false);
  const [refusals, setRefusals] = useState<InputRefusals>({});
  const [failed, setFailed] = useState(false);
  /** Envia o formulário de verdade, para o que se testou aqui não ficar como informação não salva da tela. */
  function sendComplete() {
    if (!form.current || Object.keys(costInputsRefusals(inputsOf(form.current, names))).length) return false;
    form.current.requestSubmit();
    return true;
  }
  function discard() {
    window.clearTimeout(timer.current);
    sent.current++;
    onCost(null);
    setRefusals({});
    setFailed(false);
  }
  function changed() {
    discard();
    setWorking(true);
    timer.current = window.setTimeout(() => {
      if (!sendComplete()) setWorking(false);
    }, SETTLE_MS);
  }
  async function submit() {
    if (!form.current) return;
    const inputs = inputsOf(form.current, names);
    const refused = costInputsRefusals(inputs);
    discard();
    setRefusals(refused);
    setWorking(!Object.keys(refused).length);
    if (Object.keys(refused).length) return focusFirst(form.current, refused);
    const current = sent.current;
    try {
      const quote = await simulate(api, product.productId, String(product.version), inputs);
      if (current === sent.current) onCost({ inputs, quote });
    } catch {
      if (current === sent.current) setFailed(true);
    }
    if (current === sent.current) setWorking(false);
  }
  // Ao abrir e quando o R$/hora da fábrica muda; antes da pintura, para o custo antigo não aparecer com a taxa nova.
  const start = useEffectEvent(sendComplete);
  useLayoutEffect(() => {
    start();
  }, [rates]);
  useEffect(() => () => window.clearTimeout(timer.current), []);
  return { form, working, refusals, failed, changed, submit };
}
