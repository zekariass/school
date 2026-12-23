import { connection } from "next/server";
import { appLinkResponse, appleAppSiteAssociation } from "@/lib/server/app-links";

/** iOS universal links for invitations (U-15); 404 until the deployment sets SCHOOL_WEB_IOS_APP_IDS. */
export async function GET() {
  await connection(); // the values come from the running deployment, never from the build
  return appLinkResponse(appleAppSiteAssociation());
}
