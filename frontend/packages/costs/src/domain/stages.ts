import type { components } from "@erp/shared/api/schema";
import { stageName } from "@erp/shared/navigation/routes";
import { itemAt } from "@erp/shared/domain/itemAt";

/** R$/hora gravado por nome de etapa, na grafia de cada ficha. */
export type Rates = components["schemas"]["StageRates"];
/** Um campo de R$/hora: as grafias da etapa que ele grava, o nome na tela e o valor salvo. */
export type StageField = { names: string[]; label: string; rate?: string };

/** "pintura" e "Pintura" são a mesma etapa, como nas raias do Kanban. */
const sameCase = (name: string) => name.toLocaleLowerCase("pt-BR");

const spellings = (names: string[]) => {
  const groups = new Map<string, string[]>();
  for (const name of names) groups.set(sameCase(name), [...(groups.get(sameCase(name)) ?? []), name]);
  return groups;
};

/**
 * Um campo por etapa, na ordem de [names]. As grafias com valores salvos diferentes ficam em campos separados, cada uma como
 * está na ficha, para ninguém perder um valor em silêncio; a grafia sem valor usa o de outra, quando há um só.
 */
export function stageFields(names: string[], rates: Rates): StageField[] {
  const differ = (values: string[]) => new Set(values.map(Number)).size > 1;
  return [...spellings(names)].flatMap(([key, group]): StageField[] => {
    if (differ(group.flatMap((name) => rates[name] ?? [])))
      return group.map((name) => ({ names: [name], label: name, rate: rates[name] }));
    const others = Object.entries(rates).flatMap(([name, rate]) => (sameCase(name) === key ? rate : []));
    const own = group.map((name) => rates[name]).find((rate) => rate !== undefined);
    return [
      { names: group, label: stageName(itemAt(group, 0)), rate: own ?? (differ(others) ? undefined : others[0]) },
    ];
  });
}
