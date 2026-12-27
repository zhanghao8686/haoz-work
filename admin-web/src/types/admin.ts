/** 表格、选择器和编辑表单之间共享的数据。 */
export type EntityId = number | string;

export interface Department {
  departmentId: number;
  departmentName: string;
  parentId: number;
  children?: Department[];
  preId?: number;
  nextId?: number;
}
export interface Employee {
  employeeId: number;
  actualName: string;
  departmentId: number;
  departmentName: string;
  disabledFlag: boolean;
}
export interface Role {
  roleId: number;
  roleName: string;
  disabledFlag: boolean;
  remark?: string;
}
export interface Todo {
  title: string;
  doneFlag: boolean;
  starFlag: boolean;
}
export interface Enterprise {
  enterpriseId: number;
  enterpriseName: string;
  unifiedSocialCreditCode: string;
  contact: string;
  contactPhone: string;
  email: string;
  address: string;
  createTime: string;
  createUserName: string;
  businessLicense: Attachment[];
  provinceName: string;
  cityName: string;
  districtName: string;
  enterpriseLogo: Attachment[];
}
export interface Bank {
  bankId: number;
  businessFlag: boolean;
  disabledFlag: boolean;
  bankName: string;
  accountNumber: string;
  enterpriseId: number;
}
export interface Invoice {
  invoiceId: number;
  disabledFlag: boolean;
  invoiceHeads: string;
  enterpriseId: number;
}
export interface Attachment {
  fileId: EntityId;
  fileName: string;
  fileUrl: string;
  fileKey: string;
  fileType: string;
  fileSize: number;
}
export interface VisibleRange {
  dataId: EntityId;
  dataName: string;
  dataType: number;
}
export interface Notice {
  noticeId: number;
  title: string;
  author: string;
  source: string;
  noticeTypeName: string;
  publishTime: string;
  publishDate: string;
  publishFlag: boolean;
  viewFlag: boolean;
  deletedFlag: boolean;
  documentNumber: string;
  pageViewCount: number;
  userViewCount: number;
  createTime: string;
  attachment: Attachment[];
  allVisibleFlag: boolean;
  visibleRangeList: VisibleRange[];
  contentHtml: string;
}
export interface Catalog {
  helpDocCatalogId: number;
  name: string;
  sort: number;
  parentId: number;
  children?: Catalog[];
  preId?: number;
  nextId?: number;
}
export interface HelpDoc {
  helpDocId: number;
  helpDocCatalogId: number;
  title: string;
  author: string;
  createTime: string;
  updateTime: string;
  contentHtml: string;
  pageViewCount: number;
  attachment: Attachment[];
}
export interface DictEntry {
  dataStyle?: string;
  color?: string;
  enabled?: boolean;
  dictDataId: number;
  dataLabel: string;
  dataValue: string;
  disabledFlag: boolean;
  remark: string;
  dictCode: string;
  dataId: number;
}
export interface Scope {
  dataScopeType: number;
  dataScopeTypeName: string;
  dataScopeTypeDesc: string;
  viewType: number;
  viewTypeList: { viewType: number; viewTypeName: string }[];
}
export interface TableColumn {
  title: string;
  dataIndex: string;
  columnKey?: string;
  showFlag?: boolean;
  fixed?: string | boolean;
  dragAndDropFlag?: boolean;
  width?: number | string;
  sort?: number;
}

export interface UserMessage {
  messageId: number;
  readFlag: boolean;
  title: string;
  createTime: string;
  content: string;
  messageType: number;
}

export interface UploadAttachment extends Attachment {
  name: string;
  url: string;
  preview?: string;
  status?: string;
}
export interface TraceRecord {
  dataTracerId: number;
  content: string;
  createTime: string;
  userName: string;
  ipRegion: string;
  ip: string;
  browser: string;
  os: string;
  diffOld: string;
  diffNew: string;
}
export interface AreaOption {
  value: EntityId;
  label: string;
}
export interface ChangeLog {
  changeLogId: number;
  type: number;
  content: string;
  link: string;
  updateVersion: string;
  publicDate: string;
}
export interface JobRecord {
  jobId: number;
  jobName: string;
  jobClass: string;
  enabledFlag: boolean;
  enabledLoading?: boolean;
  triggerType: string;
  triggerValue: string;
}
export interface SerialRecord {
  serialNumberId: number;
  businessName: string;
  format: string;
  ruleType: string;
  lastNumber: number;
}
export interface OperateLog {
  operateUserId: number;
  operateUserName: string;
  param: string;
  url: string;
  ip: string;
  ipRegion: string;
  createTime: string;
  browser?: string;
  os?: string;
  device: string;
  method: string;
  module: string;
  content: string;
  successFlag: boolean;
  response: string;
  failReason: string;
}
export interface MenuQuery {
  keywords?: string;
  menuType?: number;
  frameFlag?: number;
  visibleFlag?: number;
  cacheFlag?: number;
  disabledFlag?: number;
}
export interface DataDictionary {
  dictId: number;
  dictCode: string;
  disabledFlag: boolean;
}
export interface TableInfo {
  tableName: string;
  tableComment: string;
  createTime: string;
}
export interface ColumnInfo {
  columnName: string;
  columnComment: string;
  dataType: string;
  autoIncreaseFlag?: boolean;
  nullableFlag?: boolean;
  primaryKeyFlag?: boolean;
}
export interface GeneratedField extends ColumnInfo {
  label?: string;
  fieldName?: string;
  javaType?: string;
  jsType?: string;
  dict?: string | null;
  enumName?: string | null;
  showFlag?: boolean;
  width?: string | number | null;
  ellipsisFlag?: boolean;
  requiredFlag?: boolean;
  insertFlag?: boolean;
  updateFlag?: boolean;
  frontComponent?: string;
}
export interface QueryField {
  rowKey: string;
  label: string;
  fieldName: string;
  queryTypeEnum: string | number;
  columnNameList: string | string[] | null;
  width: string;
}
export interface GeneratorConfig {
  fields: GeneratedField[];
  tableFields: GeneratedField[];
  queryFields: QueryField[];
  insertAndUpdate?: {
    fieldList: GeneratedField[];
    countPerLine: number;
    isSupportInsertAndUpdate: boolean;
    pageType: string;
    width?: number;
  };
  deleteInfo?: { isSupportDelete: boolean; isPhysicallyDeleted: boolean; deleteEnum: string };
  basic?: {
    moduleName: string;
    description: string;
    copyright: string;
    backendAuthor: string;
    frontAuthor: string;
    frontDate: string;
    backendDate: string;
    javaPackageName: string;
  };
}
