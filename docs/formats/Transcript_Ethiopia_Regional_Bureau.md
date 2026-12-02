# Ethiopian secondary-school transcript: layout reference for M41

**Source:** a scanned sample supplied by the owner on 2 December 2026: a transcript issued under a **regional Bureau of Education** (the Amhara National Regional State). It is a handwritten record on a printed form, for a student who completed Grade 10.
**What this file holds:** the **structure** of the form only. The sample belongs to a real person; **no name, photograph, mark, serial number, school, place name or signature of that sample is recorded here or anywhere in the repository** (the repository is public). Do not add the scan or any copy of it.
**Use:** the input of the M41 template `report_card_templates` for the Ethiopian transcript (and, with changes, the term report card). It is **one regional form**: other regions, and the federal form, may differ, so the template must be data (a layout per country and region), never a layout hard-coded in code (D42).

## 1. Header (printed)
- Issuing authority, three lines: the regional state, "Bureau of Education", and the document title "TRANSCRIPT" (the form is in English; the regional language and the Ethiopian calendar appear in the handwritten parts).
- **Serial number** of the form (a printed, pre-numbered stock number, top right).
- **Photograph** of the student (top right), with the school's seal stamped across its corner.

## 2. Identification block (labelled lines)
| Field | Notes |
|---|---|
| School | the school's name |
| Woreda | an administrative area |
| Zone | an administrative area |
| Tel. No., P.O. Box, Fax | contact lines of the school |
| Name of the student | full name (three parts) |
| Sex, Age | |
| Date of admission | an **Ethiopian-calendar** year (E.C.) |
| Date of leaving | an Ethiopian-calendar year (labelled "E.C.") |

Dates are Ethiopian-calendar years. Display and storage follow the platform rule: store Gregorian dates, display Ethiopian through `@school/calendar` with an explicit zone.

## 3. Results grid
Two side-by-side column groups, **one per academic year**, each headed by **grade and section** ("Grade 9 Sec. A", "Grade 10 Sec. D") and the **year (E.C.)**. Inside each group three columns: **Semester I, Semester II, Average (AVE.)**, where AVE. is the mean of the two semesters (for example 69 and 50 give 59.5: rounded to one decimal, halves kept).
- Rows: the **subjects of the grade**, numbered 1 to 10 plus two spare rows. The subjects on the sample: Amharic, English, Mathematics, Physics, Chemistry, Biology, Geography, History, Civic and Ethical (education), H.P. Education (health and physical education). Subject lists differ by grade and stream: **data per school grade level, not code**.
- A **Remarks** column to the right of the second group.
- Footer rows for each semester and for the average: **Total** (sum of the subject marks), **Average** (total divided by the number of subjects, two decimals), **Rank** (the student's rank in the class for that semester and for the average: the ranking rule and who may see it are the school's setting, D25 and D26), and **Conduct** (a letter grade per year).

## 4. Certification block
1. "This transcript is prepared by" with name, signature and date (the preparer).
2. "The student's academic record shows he/she has" completed (or not) a stated grade (the **promotion or completion decision**, free text on the form: a coded value plus a localised sentence in the template).
3. **Director's name**, signature and date.
4. The **school seal** (stamp) over the signatures.

## 5. What the platform must provide for this template
- **Per student and year:** the class, grade level and section, the year, the two semester marks per subject and their average, total, average, rank (setting-dependent) and conduct: all from the published `period_results` and `period_grades` of M40 (M40 holds semesters as academic periods; the average of two semesters is a template rule, not a database column).
- **Several years on one page** (a transcript lists a grade 9 and a grade 10 side by side): the M41 transcript covers all of this school's published years (D27), laid out two years per page; a student with more years gets more pages.
- **Identification fields** from the student's profile and the school: name, sex, age (computed at issue), admission and leaving years (the leaving year only for a student who left or graduated), the school's name, woreda, zone, phone, P.O. box and fax. **Woreda and zone are administrative areas of the school's country** (data, `administrative_areas`), not typed text. P.O. box and fax are optional school contact fields (add if missing).
- **Signatures and seal:** the preparer and the director as named school staff (a second person signs: `signed_by` is not `issued_by`, M41 step 4), the seal and the director's signature as school branding images (media purpose `BRANDING`) placed in the template; a digital mark is not a substitute for the school's own stamp unless the Ministry accepts it (an owner and counsel question).
- **Verification:** the form has no QR; the platform adds a verification token and QR (M41 step 3) outside the printed layout's fixed areas.
- **Serial number:** the printed form's pre-numbered serial stock does not exist on a generated PDF; the platform's `transcript_no` (numbered per school) takes its place unless the regional bureau requires its own numbering (open question).

## 6. Open questions for the owner
1. Is this regional form the one pilot schools must use, or is there a federal or other regional format? (One template per region is possible.)
2. Is a **generated PDF, signed and sealed digitally**, accepted by the bureau and by receiving schools, or must the school print it on the pre-numbered stock and stamp it by hand? This decides whether the template targets the pre-printed form (print only the variable data in the right places) or reproduces the whole form.
3. Passing marks, promotion rules and the **grading scale** (the sample shows numeric marks out of 100 with averages; the conduct is a letter grade): national or per school?
4. Rank on a transcript: shown on this form (the sample prints a rank per semester and for the average): the setting `grading.rank.visibility` is OWN or STAFF today; a transcript is a document for the student: confirm it shows the student's own rank.
5. The PDF engine (M41 step 1 ADR): it must handle Ethiopic (Ge'ez) script and shaping; the form itself is Latin.
