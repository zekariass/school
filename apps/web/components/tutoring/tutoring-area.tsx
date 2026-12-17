"use client";

import { DirectoryGate } from "@/components/tutor-directory/gate";
import type { DirectoryCapabilities } from "@/lib/tutor-directory/types";
import { TutoringTabs } from "./tutoring-tabs";

/**
 * The frame of every family page of the marketplace: nothing is drawn (not even the tabs) unless the API says this person may
 * use the directory (`GET /tutor-directory/capabilities`), then the tabs and the page. A student's account and a country where
 * the marketplace is off see the page of an address that does not exist.
 */
export function TutoringArea({ children }: { children: (capabilities: DirectoryCapabilities) => React.ReactNode }) {
  return (
    <DirectoryGate>
      {(capabilities) => (
        <div className="flex flex-col gap-6">
          <TutoringTabs />
          {children(capabilities)}
        </div>
      )}
    </DirectoryGate>
  );
}
