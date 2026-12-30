import React, { useState } from "react";
import { stageName } from "@erp/shared/navigation/routes";
import {
  inherited,
  isAllowed,
  scopedModules,
  setAllowed,
  toggledRules,
  type Directory,
  type Rule,
} from "../domain/administration";

/**
 * Permissões por módulo em checkboxes. Já vêm marcadas as que as equipes e o perfil da pessoa concedem naquele escopo
 * ([inherited]: na unidade inteira, só o perfil da unidade); marcar ou desmarcar grava apenas a exceção em relação a
 * eles, no escopo de todos os setores ou de um setor. A caixa marca junto o que exige e desmarca o que a exige
 * ([toggledRules]).
 */
export function Rules({
  directory,
  rules,
  teamIds,
  profileId,
  change,
}: Readonly<{
  directory: Directory;
  rules: Rule[];
  teamIds: string[];
  profileId: string | null;
  change: (rules: Rule[]) => void;
}>) {
  const [sector, setSector] = useState("");
  const sectorId = sector || null;
  const base = (key: string) => inherited(directory, { teamIds, profileId, rules }, key, sectorId);
  const checked = (key: string) => isAllowed(rules, key, sectorId, base(key));
  const setAll = (keys: Rule["key"][], value: boolean) =>
    change(keys.reduce((next, key) => setAllowed(next, { key, sectorId }, value, base(key)), rules));
  return (
    <section className="ua-rules">
      <div className="ua-heading">
        <h3>Permissões por módulo</h3>
        <label>
          {"Aplicar aos registros de"}
          <select value={sector} onChange={(e) => setSector(e.target.value)}>
            <option value="">Todos os setores da unidade</option>
            {directory.sectors.map((s) => (
              <option key={s.id} value={s.id}>
                {stageName(s.name)}
              </option>
            ))}
          </select>
        </label>
      </div>
      <p className="ua-hint">
        Vêm marcadas as permissões que o perfil e as equipes selecionadas concedem nos registros escolhidos; em todos os
        setores da unidade, só as do perfil da unidade inteira. Marque ou desmarque para ajustar só este usuário. Num
        setor aparecem só Ordens de produção, Kanban, Pessoas do setor, Painel do turno e Produtividade: os demais
        módulos valem só em todos os setores da unidade. Também não aparecem as ações que só valem na unidade inteira,
        como Criar OS, Liberar OS e Encerrar OS.
      </p>
      {scopedModules(directory, sectorId).map((module) => {
        const keys = [...module.actions, ...module.fields].map((option) => option.key);
        const all = keys.every(checked);
        const marked = keys.filter(checked).length;
        return (
          <details key={module.id} open={module.id === "board" || undefined}>
            <summary>
              {module.name} · {marked} de {keys.length} marcadas
            </summary>
            <label className="ua-check ua-all">
              <input type="checkbox" checked={all} onChange={() => setAll(keys, !all)} />
              {all ? "Desmarcar todos" : "Marcar todos"} · {module.name}
            </label>
            {(
              [
                ["Ações", module.actions],
                ["Informações visíveis nesta tela", module.fields],
              ] as const
            ).map(
              ([heading, options]) =>
                options.length > 0 && (
                  <fieldset key={heading}>
                    <legend>{heading}</legend>
                    <div className="ua-checks">
                      {options.map((option) => (
                        <label key={option.key}>
                          <input
                            type="checkbox"
                            aria-label={module.name + " · " + option.label}
                            checked={checked(option.key)}
                            onChange={() => change(toggledRules(module, rules, { key: option.key, sectorId }, base))}
                          />
                          {option.label}
                        </label>
                      ))}
                    </div>
                  </fieldset>
                ),
            )}
          </details>
        );
      })}
    </section>
  );
}
