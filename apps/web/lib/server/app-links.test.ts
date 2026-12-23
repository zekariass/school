import { describe, expect, it } from "vitest";
import { androidAssetLinks, appLinkResponse, appleAppSiteAssociation, INVITE_LINK_PATH } from "./app-links";

const FINGERPRINT = Array.from({ length: 32 }, (_, i) => i.toString(16).padStart(2, "0").toUpperCase()).join(":");

describe("apple-app-site-association", () => {
  it("is not served until the deployment names the app", () => {
    expect(appleAppSiteAssociation({})).toBeNull();
    expect(appleAppSiteAssociation({ SCHOOL_WEB_IOS_APP_IDS: " , " })).toBeNull();
  });

  it("claims only invitation links for the named apps", () => {
    expect(appleAppSiteAssociation({ SCHOOL_WEB_IOS_APP_IDS: "ABCDE12345.org.example.app, ABCDE12345.org.example.app" })).toEqual({
      applinks: { details: [{ appIDs: ["ABCDE12345.org.example.app"], components: [{ "/": INVITE_LINK_PATH, comment: "Invitation links" }] }] },
    });
  });

  it("refuses a malformed app id instead of claiming links for the wrong app", () => {
    expect(appleAppSiteAssociation({ SCHOOL_WEB_IOS_APP_IDS: "org.example.app" })).toBeNull();
    expect(appleAppSiteAssociation({ SCHOOL_WEB_IOS_APP_IDS: "abcde12345.org.example.app" })).toBeNull();
    expect(appleAppSiteAssociation({ SCHOOL_WEB_IOS_APP_IDS: "ABCDE12345.org.example.app,broken" })).toBeNull();
  });
});

describe("assetlinks.json", () => {
  it("needs both the package and at least one fingerprint", () => {
    expect(androidAssetLinks({})).toBeNull();
    expect(androidAssetLinks({ SCHOOL_WEB_ANDROID_PACKAGE: "org.example.app" })).toBeNull();
    expect(androidAssetLinks({ SCHOOL_WEB_ANDROID_CERT_SHA256: FINGERPRINT })).toBeNull();
  });

  it("names the package and its signing certificates, fingerprints in upper case", () => {
    expect(androidAssetLinks({ SCHOOL_WEB_ANDROID_PACKAGE: "org.example.app", SCHOOL_WEB_ANDROID_CERT_SHA256: FINGERPRINT.toLowerCase() })).toEqual([
      {
        relation: ["delegate_permission/common.handle_all_urls"],
        target: { namespace: "android_app", package_name: "org.example.app", sha256_cert_fingerprints: [FINGERPRINT] },
      },
    ]);
  });

  it("refuses a malformed package or fingerprint", () => {
    expect(androidAssetLinks({ SCHOOL_WEB_ANDROID_PACKAGE: "app", SCHOOL_WEB_ANDROID_CERT_SHA256: FINGERPRINT })).toBeNull();
    expect(androidAssetLinks({ SCHOOL_WEB_ANDROID_PACKAGE: "org.example.app", SCHOOL_WEB_ANDROID_CERT_SHA256: "AA:BB" })).toBeNull();
  });
});

describe("the answer", () => {
  it("is a bare 404 when not configured and cached JSON otherwise", async () => {
    const missing = appLinkResponse(null);
    expect(missing.status).toBe(404);
    expect(await missing.text()).toBe("");
    const served = appLinkResponse({ ok: true });
    expect(served.status).toBe(200);
    expect(served.headers.get("content-type")).toContain("application/json");
    expect(served.headers.get("cache-control")).toBe("public, max-age=3600");
  });
});
