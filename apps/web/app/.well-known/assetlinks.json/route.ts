import { connection } from "next/server";
import { androidAssetLinks, appLinkResponse } from "@/lib/server/app-links";

/** Android App Links for invitations (U-15); 404 until the deployment sets the package and certificate fingerprints. */
export async function GET() {
  await connection(); // the values come from the running deployment, never from the build
  return appLinkResponse(androidAssetLinks());
}
