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

## 6. Owner decisions (2 December 2026) and what is still open
1. **The form is the national format** (the sample happens to be issued under a regional bureau, but the owner confirmed the layout is the national one). It holds **two years** of marks side by side; the template must also produce a **single-year** result (one group of columns, for a student with one year or a one-year request). A student with more years gets more pages or a selection of years (M41 decides: two years per page, a transcript lists all published years of this school; a "years to include" choice at issue).
2. **The system fills the marks and the courses; the school prints the document and stamps and signs it by hand.** So M41 targets a **print-ready layout** (A4, the form's structure reproduced with the variable data filled in: identification block, subject rows, semesters, averages, total, average, rank, conduct, the completion sentence) with **empty areas for the signatures and the school seal**; no digital signature or seal image is required. The verification QR (M41 step 3) stays optional and sits outside the form's fixed areas. Whether the pre-numbered form stock is used (print only the data onto a pre-printed sheet) is a **print option**: offer both a full layout and a data-only layout aligned to the stock, and let the school choose per printer.
3. **The grading scale is national.** One national scale as seeded data (marks out of 100 and the national conduct grades), **not** a per-school setting; the passing mark and the promotion rule are national too (confirm the exact values from the Ministry's guideline when the template is built: the sample shows semester marks, their average, a total, a class average and a conduct letter).
4. **Rank is shown on the transcript** (the student's own rank per semester and for the average), exactly as the sample. A school that sets `grading.rank.visibility` to NONE is a conflict to resolve in M41: the transcript follows the document rule (rank printed) only for **a transcript issued to the student or their guardian for that student**, never in any list; decide in the M41 ADR whether the transcript overrides the school's visibility setting or the setting must be OWN or STAFF for the rank to print.
5. **PDF engine (ADR in M41):** still to decide: it must handle Ethiopic (Ge'ez) script and shaping (the form is Latin, but names, remarks and the Amharic subject names are Ge'ez).
