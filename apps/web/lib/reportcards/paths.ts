/** Where the families' documents live. Only ids are ever put in a path. */
export const myDocumentsPath = (): string => "/documents";

export const schoolDocumentsPath = (schoolId: string): string => `/documents/${schoolId}`;

export const familyDocumentsPath = (): string => "/family/documents";
