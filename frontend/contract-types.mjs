import ts from "typescript";

const READS = new Set(["useRead", "usePagedRead"]);
const CONTRACT = "/shared/src/api/schema.d.ts";

const fromContract = (symbol) =>
  symbol?.declarations?.some((declaration) => declaration.getSourceFile().fileName.endsWith(CONTRACT)) ?? false;

/**
 * O tipo da resposta da API vem do `docs/openapi.json`: cada campo do que `useRead`, `usePagedRead` e o `ApiClient` devolvem
 * está declarado no `schema.d.ts`. Assim o campo que muda no contrato quebra a compilação da tela que o usa. O tipo mais
 * estreito deriva do contrato (`Schemas["Sale"] & { kind: "a" }`, `Pick`); número e texto soltos não têm campo a perder.
 */
export default {
  meta: {
    type: "problem",
    schema: [],
    messages: {
      handmade: 'Tipo de resposta escrito à mão ({{names}}): use components["schemas"], do contrato.',
      untyped: "{{name}} sem o tipo da resposta: escreva-o entre <>, do contrato.",
      cast: "Conversão da resposta da API: dê à chamada o tipo do contrato, entre <>.",
    },
  },
  create(context) {
    const { program, esTreeNodeToTSNodeMap } = context.sourceCode.parserServices;
    const checker = program.getTypeChecker();

    function handmade(declared) {
      const type = checker.getBaseConstraintOfType(declared) ?? declared;
      if (type.isUnion()) return type.types.flatMap(handmade);
      if (checker.isArrayType(type)) return checker.getTypeArguments(type).flatMap(handmade);
      if (type.isTypeParameter()) return [type.symbol.name];
      if (!(type.flags & (ts.TypeFlags.Object | ts.TypeFlags.Intersection))) return [];
      const fields = type.getProperties();
      if (fields.length === 0) return fromContract(type.symbol) ? [] : [checker.typeToString(type)];
      return fields.filter((field) => !fromContract(field)).map((field) => field.name);
    }

    const isClient = (type) => type?.aliasSymbol?.name === "ApiClient";

    /** O cliente que envolve outro repassa o tipo que a tela escolheu, e a regra o confere na tela. */
    function relays(call) {
      const wrapper = ts.findAncestor(call, (n) => ts.isArrowFunction(n) && isClient(checker.getContextualType(n)));
      return wrapper !== undefined;
    }

    const calls = (call) => isClient(checker.getTypeAtLocation(call.expression));

    function response(node, call) {
      if (READS.has(node.callee.name)) return call.typeArguments && checker.getTypeFromTypeNode(call.typeArguments[0]);
      const reads = calls(call) && !relays(call);
      return reads ? checker.getTypeArguments(checker.getTypeAtLocation(call))[0] : undefined;
    }

    return {
      CallExpression(node) {
        const { name } = node.callee;
        if (READS.has(name) && !node.typeArguments) context.report({ node, messageId: "untyped", data: { name } });
        const type = response(node, esTreeNodeToTSNodeMap.get(node));
        const names = type ? [...new Set(handmade(type))] : [];
        if (names.length) context.report({ node, messageId: "handmade", data: { names: names.join(", ") } });
      },
      TSAsExpression(node) {
        const inner = node.expression.type === "AwaitExpression" ? node.expression.argument : node.expression;
        if (inner.type !== "CallExpression") return;
        if (READS.has(inner.callee.name) || calls(esTreeNodeToTSNodeMap.get(inner)))
          context.report({ node, messageId: "cast" });
      },
    };
  },
};
