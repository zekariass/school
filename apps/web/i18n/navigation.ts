export { redirect, usePathname, useRouter, getPathname } from "./navigation-base";
/** The locale-aware `Link`: it does not prefetch while the data saver is on (an explicit `prefetch` prop still wins). */
export { SaverLink as Link } from "@/components/saver-link";
