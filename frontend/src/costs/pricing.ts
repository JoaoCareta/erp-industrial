import {formatCents,minorUnits} from "../quantity";

export const rateLabels={commission:"Comissão",fixed:"Taxa fixa",payment:"Meio de pagamento",tax:"Imposto"};
export type RateKey=keyof typeof rateLabels;
export const rateKeys=Object.keys(rateLabels) as RateKey[];
export type Rates=Record<RateKey,number|null>;
/** Monetary values are cents, while one percentage point is 100 basis points. Null is an unconfigured rate. */
export type CostFields={costs:boolean;prices:boolean;margin:boolean};
export type Channel={visibleFields?:CostFields;id:string;name:string;active:boolean;rates:Rates;ref:number|null;fixedOverride:number|null};
export type ChannelPatch={name?:string;active?:boolean;rates?:Partial<Rates>;ref?:number|null;fixedOverride?:number|null};
export type WriteChannel=(id:string,patch:ChannelPatch,productSetting?:boolean)=>Promise<void>;
export type PreparedSale={productId:string;channelId:string;channel:string;unitPrice:string;referencePrice:string|null};
export type CostInputs={method:string;external:string;stages:{name:string;rate:string}[]};
export type Quote={materials:{name:string;quantity:string;unit:string;unitCost:string|null;amount:string|null}[];
  stages:{name:string;minutes:string;rate:string;amount:string}[];external:string;materialTotal:string|null;labor:string;direct:string|null;price:string|null};

export const decimal=(cents:number)=> (cents/100).toFixed(2);
export const currency=(cents:number|bigint)=>"R$ "+formatCents(BigInt(cents));
export const percent=(bps:number|bigint)=>formatCents(BigInt(bps))+"%";
export function asUnits(raw:string,max=999999999999999):number|null {
  if(!/^\d{1,13}(?:\.\d{1,2})?$/.test(raw))return null;
  const units=Number(minorUnits(raw));
  return units<=max?units:null;
}
/** Round each percentage deduction to the nearest cent, including exact half cents. */
export function portion(cents:number,bps:number) {
  return Number((BigInt(cents)*BigInt(bps)+5000n)/10000n);
}
/** Percentage of a positive basis, including negative results, rounded to two decimal places. */
export function percentageOf(amount:bigint,basis:number) {
  const denominator=BigInt(basis);
  const magnitude=amount<0n?-amount:amount;
  const rounded=(magnitude*10000n+denominator/2n)/denominator;
  return amount<0n?-rounded:rounded;
}
export function actualRate(channel:Channel,key:RateKey) {
  return key==="fixed" ? channel.fixedOverride??channel.rates.fixed : channel.rates[key];
}
export function feeAt(channel:Channel,key:RateKey,price:number|null) {
  const rate=actualRate(channel,key);
  if(rate===null || price===null)return null;
  return key==="fixed"?rate:portion(price,rate);
}
