import type { IdCard, IdCardTemplate } from "./cards";
import type { NumberFormat } from "./format";

/** Test data for the ID-card screens (the shapes of the API's answers). */

export const card = (over: Partial<IdCard> = {}): IdCard => ({
  cardNo: "ID-000001",
  classNames: ["Grade 4A"],
  displayName: "Abebe Kebede",
  hasQr: true,
  id: "card-1",
  issuedAt: "2026-12-01T08:00:00Z",
  schoolId: "sch-1",
  schoolName: "Sunrise Primary",
  state: "ACTIVE",
  studentId: "stu-1",
  studentNumber: "AAS/26/00001-4",
  subjectType: "STUDENT",
  templateId: "tpl-1",
  validUntil: "2027-12-01",
  ...over,
});

export const template = (over: Partial<IdCardTemplate> = {}): IdCardTemplate => ({
  active: true,
  createdAt: "2026-11-01T00:00:00Z",
  id: "tpl-1",
  layout: { size: "CR80", fields: ["NAME", "CLASS", "STUDENT_NUMBER", "VALID_UNTIL", "SCHOOL_NAME"], accent: "PRIMARY", showLogo: true },
  name: "Student card",
  showsPhoto: true,
  showsQr: true,
  subjectType: "STUDENT",
  validityMonths: 12,
  ...over,
});

export const format = (over: Partial<NumberFormat> = {}): NumberFormat => ({
  active: true,
  checkDigit: true,
  createdAt: "2026-11-01T00:00:00Z",
  id: "fmt-1",
  includeYear: true,
  nextNumber: "AAS/26/00042-7",
  prefix: "AAS",
  resetPolicy: "NEVER",
  seqWidth: 5,
  ...over,
});
