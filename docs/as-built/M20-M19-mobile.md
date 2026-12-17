**As built: M20 full portfolio and M19 digital library, phone slice (branch `m20-m19-mobile/portfolio-library`).** Mobile screens and shared messages only; no backend, API or migration change. Both stay off until a school switches them on: portfolio parts show only with `capabilities.fullEnabled` or an item's `feedbackCount`, the library entry only when `GET .../library/capabilities` of one of the caller's schools answers.

**Portfolio (M20)**

- Student: from "My portfolio", collections (list, view, create and edit with name, description, kind, class, audience of at most guardians, pieces in tapping order) and the showcases. Submit, change again, archive, unarchive and delete come from the collection's `capabilities`; "New collection" from `studentMayCurate`.
- Formal teacher feedback with rubric levels and scores is read on the item page when `feedbackCount` is above zero.
- Family: the child's portfolio page lists the child's collections the API returns, for schools with the full portfolio on.
- Showcases: school or class, from "My portfolio" and a teacher's class page, shown as answered. A school-level feature is named on the item.
- Notification path `/portfolio/collections/{id}` opens `/portfolio/collection/{id}`.

**Library (M19)**

- Entry card on the student home and on every role's profile tab. `/library` (school chips, resources with title search, kind and category filters, collections), `/library/resource/{id}`, `/library/collection/{id}`. Reading only.
- Viewer: picture (MEDIUM, SMALL under the data saver with "Load full quality"), the API's first-page PDF preview (on a press under the data saver), audio from a one-time original link where `canDownload`, links in the in-app browser (plain http/https only, host shown), "Open file" only with `canDownload` and never for a picture. THUMB in lists. No link or file is kept.
- Report: `LIBRARY_RESOURCE` through the shared sheet when `canReport`, with the two extra reasons (copyright, wrong information).
- Privacy: queries under the memory-only root `library` (in `lib/query/persistence.ts`, tested), three-minute `gcTime`, ids only in routes, nothing logged (`lib/library/privacy.test.ts`).

**API gaps and limits**

- No list of a person's collections without a school and student id; teachers find collections only through the review queue.
- A collection `PATCH` cannot clear its class or subject.
- No "may read feedback" flag; the phone follows `feedbackCount`.
- A view-only PDF can be read only as its first page (M19 follow-up 2).
- A library resource carries grade and subject ids without names; the phone shows neither and offers no grade or subject filter.

**Not on the phone:** collection review, writing feedback, featuring at school level, collection history, objective tags (portfolio and library), library uploads, management and takedown.

**Not verified:** no run on a device or simulator and no request against a running API; audio playback and the in-app browser need a device check. The Amharic texts need a native speaker.

**Conventions for `CLAUDE.md` (Mobile):** *Library (`lib/library`, `components/library`, `app/library`):* reading only; memory only under the `library` root; controls only from the library and resource `capabilities`; the original of a file is fetched on a press, only with `canDownload`, and never cached; outside links only through `safeLink`. *Full portfolio:* M20 parts only from `fullEnabled`, `studentMayCurate`, `feedbackCount` and a collection's `capabilities`; collections are offered at most to guardians.
