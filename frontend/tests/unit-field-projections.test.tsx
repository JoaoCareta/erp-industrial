import React from "react";
import {cleanup,fireEvent,render,screen} from "@testing-library/react";
import {afterEach,expect,test,vi} from "vitest";
import {Sales} from "../src/sales/Sales";
import {Purchasing} from "../src/purchasing/Purchasing";
import {Costs} from "../src/costs/Costs";
import {Outsourcing} from "../src/outsourcing/Outsourcing";
import {Workspace,type RequestApi} from "../src/Workspace";

afterEach(cleanup);

test.each([
  [["stock.open","stock.read","purchases.open","purchases.read","costs.open","costs.read","sales.open","sales.read","outsourcing.open","outsourcing.read"],"Nenhum módulo liberado"],
  [["outsourcing.open","outsourcing.read","outsourcing.unit","outsourcing.write"],"Terceiros"],
])("a navegação usa as ações de leitura e escrita válidas para a unidade",async(actions,heading)=>{
  const paths:string[]=[];
  const fetch=vi.fn(async(path:string)=>{
    paths.push(path);
    if(path.endsWith("/me/context"))return Response.json({accountId:"p",units:[{id:"f",groupName:"Grupo",name:"Fábrica",actions,managed:true,sectors:[]}]});
    return Response.json([]);
  });
  vi.stubGlobal("fetch",fetch);
  try {
    render(<Workspace token={async()=>"access"} logout={()=>{}}/>);
    await screen.findByRole("heading",{name:heading});
    if(heading==="Terceiros")await screen.findByText("Nenhum lote encontrado.");
    expect(paths.filter(p=>p!=="/api/me/context")).toEqual(heading==="Terceiros"?["/api/units/f/outsourcing"]:[]);
    expect(screen.queryByText("Nova remessa")).toBeNull();
    expect(screen.queryByRole("button",{name:"Permissões"})).toBeNull();
  } finally {vi.unstubAllGlobals();}
});
function reading(values:Record<string,unknown>) {
  return vi.fn(async(path:string)=>values[path]) as unknown as RequestApi;
}

test("vendas preserva quantidade e expedição quando os preços foram ocultados",async()=>{
  const api=reading({"sales/products":[{productId:"p",name:"Kit",balance:{opening:0,produced:3,sold:2,returned:0,physical:1,reserved:0,available:1}}],
    sales:[{id:"v",productId:"p",date:"2026-12-01",channel:"Loja",quantity:2,status:"legacy",unitPrice:null,total:null}]});
  render(<Sales api={api} scope="x" canSell={false} canOpen={false}/>);
  fireEvent.click(await screen.findByRole("button",{name:/Loja · 2 kits/}));
  expect(screen.getByRole("heading",{name:"Kit · Venda histórica"})).toBeTruthy();
  expect(screen.queryByText(/R\$/)).toBeNull();
});

test("compras exibe fornecedores, materiais e quantidades quando o gasto está oculto",async()=>{
  const api=reading({"purchases/materials":[{id:"m",name:"Chapa",unitId:"u",unitCode:"UN",canReceive:true}],
    purchases:[{id:"c",materialId:"m",date:"2026-12-01",supplier:"Metal",quantity:"12",reversed:false}],
    "purchases/summary?materialId=m&supplier=":{quantity:"12",amount:null,average:null,last:null}});
  render(<Purchasing api={api} scope="x" canWrite={false}/>);
  fireEvent.change(await screen.findByLabelText("Material do resumo"),{target:{value:"m"}});
  await screen.findByText("Quantidade: 12");
  expect(screen.getByText(/Metal · Chapa · 12/)).toBeTruthy();
  expect(screen.queryByText(/R\$|Gasto|Último preço/)).toBeNull();
});

test("remessa sem valores conserva lotes e histórico físico",async()=>{
  const lot={id:"l",lotNumber:4,number:1,piece:"Kit",partner:"Oficina",date:"2026-12-01",quantity:20,contractUnit:"kit",delivered:5,pending:15,
    withPartner:15,releaseOnCompletion:true,releasedOn:null,deliveries:[],supplements:[],unitPrice:null,serviceOnReturned:null};
  render(<Outsourcing api={reading({outsourcing:[lot]})} scope="x" canWrite={false} initialId="l"/>);
  await screen.findByRole("heading",{name:"Entregas recebidas"});
  expect(screen.queryByText(/R\$/)).toBeNull();
});

test("preços liberados aparecem sem taxas, margens, custos ou resultado calculado",async()=>{
  const fields={prices:true,margin:false,costs:false};
  const product={productId:"p",name:"Kit",version:1,visibleFields:fields};
  const channel={id:"c",name:"Loja",active:true,ref:12000,visibleFields:fields,rates:{commission:null,tax:null,payment:null,fixed:null},fixedOverride:null};
  const api=reading({"costs/products":[product],"costs/products/p/versions/1/stages":["Corte"],"costs/channels?productId=p":[channel]});
  render(<Costs api={api}/>);
  await screen.findByRole("option",{name:"Kit · V1"});
  fireEvent.change(screen.getByLabelText("Produto e versão"),{target:{value:"p|1"}});
  await screen.findByText("Corte");
  fireEvent.click(screen.getByRole("button",{name:"Preços por canal"}));
  await screen.findByText("R$ 120,00");
  expect(screen.queryByText(/Resultado estimado|Comissão|Calcular custo|Custo direto/)).toBeNull();
});
test("margens e comissão autorizadas não exibem preço, custo nem canais inativos",async()=>{
  const fields={prices:false,margin:true,costs:true};
  const product={productId:"p",name:"Kit",version:1,visibleFields:fields};
  const channel={id:"c",name:"Canal A",active:true,ref:null,visibleFields:fields,rates:{commission:725,tax:null,payment:null,fixed:50},fixedOverride:75};
  let routeFail=true;
  const api=vi.fn(async(path:string)=>{
    if(path==="costs/products")return [product];
    if(path.endsWith("/stages")){if(routeFail){routeFail=false;throw Error();}return ["Corte"];}
    return [channel,{...channel,id:"z",name:"Inativo",active:false}];
  }) as RequestApi;
  render(<Costs api={api} canSimulate={false}/>);
  await screen.findByRole("option",{name:"Kit · V1"});
  fireEvent.change(screen.getByLabelText("Produto e versão"),{target:{value:"p|1"}});
  await screen.findByText("Não foi possível carregar o roteiro.");
  fireEvent.click(screen.getByRole("button",{name:"Tentar novamente"}));
  await screen.findByText("Corte");
  fireEvent.click(screen.getByRole("button",{name:"Preços por canal"}));
  await screen.findByText("7,25%");
  expect(screen.getByText("R$ 0,50")).toBeDefined();
  expect(screen.getByText("R$ 0,75")).toBeDefined();
  expect(screen.queryByText(/Preço de referência|Inativo|Calcular custo/)).toBeNull();
});

test("ao recarregar configurações com visibilidade parcial mostra a relação vazia dos canais ativos",async()=>{
  const fields={prices:true,margin:false,costs:true};
  const api=reading({"costs/products":[],"costs/channels":[{id:"c",name:"Canal B",active:false,visibleFields:fields}]});
  render(<Costs api={api} canManage/>);
  fireEvent.click(screen.getByRole("button",{name:"Configurar canais"}));
  await screen.findByText("Nenhum canal ativo.");
  expect(screen.queryByRole("button",{name:"Editar Comissão"})).toBeNull();
});

test("lote liberado mantém a data de liberação com preço oculto",async()=>{
  const lot={id:"l",lotNumber:4,number:1,piece:"Kit",partner:"Oficina",date:"2026-12-01",quantity:2,contractUnit:"kit",delivered:2,pending:0,
    withPartner:0,releaseOnCompletion:true,releasedOn:"2026-12-02",deliveries:[],supplements:[],unitPrice:null,serviceOnReturned:null};
  render(<Outsourcing api={reading({outsourcing:[lot]})} scope="x" canWrite={false} initialId="l"/>);
  await screen.findByText("Serviço liberado em 2026-12-02");
  expect(screen.queryByText(/R\$/)).toBeNull();
});
