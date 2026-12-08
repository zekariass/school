import type { components } from '@school/api-client';

type S = components['schemas'];

export type LibraryResource = S['LibraryResource'];
export type LibraryResourcePage = S['CursorPageLibraryResource'];
export type LibraryCapabilities = S['LibraryCapabilities'];
export type LibraryCategory = S['LibraryCategory'];
export type LibraryCollection = S['LibraryCollection'];
export type LibraryCollectionPage = S['CursorPageLibraryCollection'];
export type LibraryCollectionDetail = S['LibraryCollectionDetail'];
