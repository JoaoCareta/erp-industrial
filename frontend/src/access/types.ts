export type Capability = "people.write" | "people.delete" | "people.preview" | "people.delegate" | "teams.write" | "teams.delete";
export type Named = {id:string; name:string};
export type Rule = {key:string; sectorId:string|null; decision:"allow"|"deny"};
export type Permission = {key:string; label:string};
export type AccessModule = Named & {actions:Permission[]; fields:Permission[]};
export type Person = Named & {
  login:string;
  administrator:boolean;
  revision:number;
  teamIds:string[];
  rules:Rule[];
  effective?:{moduleId:string; access:string; scope:string}[];
};
export type Team = Named & {sectorId:string; rights:string[]; revision:number};
export type Directory = {
  capabilities:Capability[];
  people:Person[];
  teams:Team[];
  sectors:Named[];
  modules:AccessModule[];
};
export type PersonInput = Pick<Person,"name"|"login"|"administrator"|"teamIds"|"rules"> & {temporaryPassword?:string};
export type TeamInput = Pick<Team,"name"|"sectorId"|"rights"> & {memberIds:string[]};
export type Preview = {
  available:boolean;
  lanes:{name:string; cards:{order:string; label:string; fields:{label:string; value:string}[]}[]}[];
};
/** Memberships come from the directory snapshot confirmed by the server. */
export function teamMembers(directory:Directory,teamId:string):Person[] {
  return directory.people.filter(person=>person.teamIds.includes(teamId));
}

export type EditorProps<T> = {
  directory:Directory;
  busy:boolean;
  onCancel:()=>void;
  onSave:(data:T)=>void;
};
