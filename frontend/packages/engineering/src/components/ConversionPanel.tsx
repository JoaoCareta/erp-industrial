import React, { useContext, useState } from "react";
import { decimalFromNumber } from "@erp/shared/domain/decimal";
import { displayQuantity } from "@erp/shared/format/quantity";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { conversionPath, convertProduct } from "../api";
import type { Catalog, Kind } from "../domain/catalog";
import {
  chooseRoute,
  conversionRequest,
  keepDirect,
  routeOptions,
  routeText,
  startConversion,
  usesPublished,
  type Conversion,
  type ConversionProposal,
  type ConvertingPart,
} from "../domain/conversion";
import { PartEditor } from "./PartEditor";
import { SectorSteps } from "./SectorSteps";
import type { Run } from "./useRun";

type Props = {
  product: string;
  all: Catalog;
  run: Run;
  close: () => void;
  done: () => void;
  onCatalog: (kind: Kind) => void;
};
type Material = ConversionProposal["materials"][number];

/** Os roteiros da peça lado a lado, quando outro produto a faz de outro jeito. */
function RouteChoices({ part, change }: Readonly<{ part: ConvertingPart; change: (part: ConvertingPart) => void }>) {
  const sectors = useContext(SectorSteps);
  const options = routeOptions(part.proposal);
  if (options.length === 1) return null;
  return (
    <fieldset className="route-choices">
      <legend>Roteiro da peça</legend>
      {options.map((option, index) => (
        <label key={option.label}>
          <input
            type="radio"
            name={"route-" + part.proposal.partId}
            checked={part.route === index}
            onChange={() => change(chooseRoute(part, index, sectors))}
          />
          <strong>{option.label}</strong> <span>{routeText(option.sheet)}</span>
        </label>
      ))}
    </fieldset>
  );
}

function MaterialChoice({
  material,
  kept,
  keep,
}: Readonly<{ material: Material; kept: boolean; keep: (keep: boolean) => void }>) {
  const name = "direct-" + material.materialId;
  return (
    <fieldset>
      <legend>
        {material.name} · {displayQuantity(decimalFromNumber(material.quantity), material.unitCode)} por unidade
      </legend>
      <label>
        <input type="radio" name={name} checked={kept} onChange={() => keep(true)} />
        <span>Manter como item direto</span>
      </label>
      <label>
        <input type="radio" name={name} checked={!kept} onChange={() => keep(false)} />
        <span>Distribuir nas peças</span>
      </label>
    </fieldset>
  );
}

/**
 * "Converter para fichas de peça" (composição, 4.7): cada peça com roteiro na linha vira o rascunho da ficha dela, com o
 * roteiro desta ficha ou o de outro produto, e cada item direto fica no produto ou vai para os insumos das peças. Nada é
 * convertido sem "Criar rascunhos", e nada é publicado.
 */
export function ConversionPanel({ product, all, run, close, done, onCatalog }: Readonly<Props>) {
  const api = useApi();
  const read = useRead<ConversionProposal>(api, conversionPath(product));
  const sectors = useContext(SectorSteps);
  const [edited, setEdited] = useState<Conversion | null>(null);
  if (read.value === "error") return <ReadError retry={read.reload} message="Não foi possível ler a conversão." />;
  if (!read.value) return <StatusLine>Consultando a conversão…</StatusLine>;
  const { materials } = read.value;
  const conversion = edited ?? startConversion(read.value, sectors);
  const replace = (next: ConvertingPart) =>
    setEdited({
      ...conversion,
      parts: conversion.parts.map((part) => (part.proposal.partId === next.proposal.partId ? next : part)),
    });
  const submit = () =>
    void run(async () => {
      await convertProduct(api, product, conversionRequest(conversion));
      done();
    });
  return (
    <form
      className="sheet-editor"
      aria-labelledby="conversion-title"
      onSubmit={(e) => {
        e.preventDefault();
        submit();
      }}
    >
      <h3 id="conversion-title">Converter para fichas de peça</h3>
      <p>
        Cada peça usa a ficha publicada dela ou ganha o rascunho de uma ficha nova, com os minutos por peça; nada é
        publicado.
      </p>
      {conversion.parts.map((part) => (
        <fieldset key={part.proposal.partId}>
          <legend>
            {part.proposal.name} · {part.proposal.quantity} por unidade
          </legend>
          <RouteChoices part={part} change={replace} />
          {usesPublished(part) ? (
            <p>Usa a ficha publicada V{part.proposal.published?.version}; nenhum rascunho desta peça é criado.</p>
          ) : (
            <PartEditor
              sheet={part.editor}
              all={all}
              change={(editor) => replace({ ...part, editor })}
              onCatalog={onCatalog}
            />
          )}
        </fieldset>
      ))}
      {materials.length > 0 && (
        <fieldset>
          <legend>Distribuir nas peças ou manter como item direto</legend>
          {materials.map((material) => (
            <MaterialChoice
              key={material.materialId}
              material={material}
              kept={conversion.direct.includes(material.materialId)}
              keep={(keep) => setEdited(keepDirect(conversion, material.materialId, keep))}
            />
          ))}
        </fieldset>
      )}
      <div className="row">
        <button type="submit">Criar rascunhos</button>
        <button type="button" onClick={close}>
          Cancelar conversão
        </button>
      </div>
    </form>
  );
}
