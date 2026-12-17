import { describe, expect, it } from 'vitest';

import type { ProfileService } from '@/lib/tutor-directory/types';

import { homeServices, onlineServices } from './services';

const services: Pick<ProfileService, 'id' | 'teachingType' | 'deliveryMode' | 'mediaFormat'>[] = [
  { id: 'v', teachingType: 'INDIVIDUAL', deliveryMode: 'ONLINE' },
  { id: 'a', teachingType: 'INDIVIDUAL', deliveryMode: 'ONLINE', mediaFormat: 'AUDIO' },
  { id: 'h', teachingType: 'INDIVIDUAL', deliveryMode: 'HOME' },
  { id: 'g', teachingType: 'GROUP', deliveryMode: 'ONLINE' },
  { id: 'gh', teachingType: 'GROUP', deliveryMode: 'HOME' },
  { teachingType: 'INDIVIDUAL', deliveryMode: 'HOME' },
];

describe('which services are asked for and which are booked', () => {
  it('asks for the individual HOME services that have an id, and never books them', () => {
    expect(homeServices(services).map((service) => service.id)).toEqual(['h']);
    expect(onlineServices(services).map((service) => service.id)).not.toContain('h');
  });

  it('books the individual online services (video and audio) and no group class', () => {
    expect(onlineServices(services).map((service) => service.id)).toEqual(['v', 'a']);
  });

  it('counts a service without a delivery mode as online, and handles no services at all', () => {
    expect(onlineServices([{ id: 'x', teachingType: 'INDIVIDUAL' }]).map((service) => service.id)).toEqual(['x']);
    expect(homeServices(undefined)).toEqual([]);
    expect(onlineServices(undefined)).toEqual([]);
  });

  it('shares no service between the two lists', () => {
    const home = new Set(homeServices(services).map((service) => service.id));
    expect(onlineServices(services).filter((service) => home.has(service.id ?? ''))).toEqual([]);
  });
});
