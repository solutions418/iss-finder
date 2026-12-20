/*
 * ISS Finder - an International Space Station finder app for Android.
 * Copyright (C) 2026 Mike Howell
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package io.github.solutions418.issfinder;

/**
 * The SGP4 orbit propagator for near-Earth satellites (orbital period under
 * 225 minutes, which includes the ISS), following Vallado, Crawford, Hujsak
 * and Kelso, "Revisiting Spacetrack Report #3" (AIAA 2006-6753), with WGS-72
 * constants as TLEs are made with. The deep-space terms aren't needed here
 * and aren't included. Output is in the TEME frame, km and km/s.
 */
public final class Sgp4 {

    // WGS-72
    static final double MU = 398600.8;
    static final double RE = 6378.135;
    static final double XKE = 60.0 / Math.sqrt(RE * RE * RE / MU);
    static final double J2 = 0.001082616, J3 = -0.00000253881, J4 = -0.00000165597;
    static final double J3OJ2 = J3 / J2;
    private static final double X2O3 = 2.0 / 3.0, TWO_PI = 2 * Math.PI;

    /** Thrown when the elements can't be propagated to the time asked for (e.g. decayed). */
    public static final class Sgp4Exception extends RuntimeException {
        public final int code;

        Sgp4Exception(int code, String msg) {
            super(msg);
            this.code = code;
        }
    }

    public final Tle tle;
    private final double bstar, ecco, argpo, inclo, mo, nodeo, noUnkozai;
    private final boolean isimp;
    private final double aycof, con41, cc1, cc4, cc5, d2, d3, d4, delmo, eta, argpdot, omgcof, sinmao,
            t2cof, t3cof, t4cof, t5cof, x1mth2, x7thm1, mdot, nodedot, xlcof, xmcof, nodecf;

    public Sgp4(Tle tle) {
        this.tle = tle;
        bstar = tle.bstar;
        ecco = tle.eccentricity;
        argpo = Math.toRadians(tle.argPerigee);
        inclo = Math.toRadians(tle.inclination);
        mo = Math.toRadians(tle.meanAnomaly);
        nodeo = Math.toRadians(tle.raan);
        double noKozai = tle.meanMotion * TWO_PI / 1440.0; // rad/min

        // ---- initl: un-Kozai the mean motion
        double eccsq = ecco * ecco;
        double omeosq = 1 - eccsq;
        double rteosq = Math.sqrt(omeosq);
        double cosio = Math.cos(inclo);
        double cosio2 = cosio * cosio;
        double ak = Math.pow(XKE / noKozai, X2O3);
        double d1 = 0.75 * J2 * (3 * cosio2 - 1) / (rteosq * omeosq);
        double del = d1 / (ak * ak);
        double adel = ak * (1 - del * del - del * (1.0 / 3.0 + 134 * del * del / 81.0));
        del = d1 / (adel * adel);
        noUnkozai = noKozai / (1 + del);
        double ao = Math.pow(XKE / noUnkozai, X2O3);
        double sinio = Math.sin(inclo);
        double po = ao * omeosq;
        double con42 = 1 - 5 * cosio2;
        con41 = -con42 - cosio2 - cosio2;
        double posq = po * po;
        double rp = ao * (1 - ecco);

        if (TWO_PI / noUnkozai >= 225) {
            throw new Sgp4Exception(0, "deep-space orbit (period over 225 min) not supported");
        }

        // ---- sgp4init
        double ss = 78.0 / RE + 1;
        double qzms2t = Math.pow((120.0 - 78.0) / RE, 4);
        isimp = rp < 220.0 / RE + 1;
        double sfour = ss, qzms24 = qzms2t;
        double perige = (rp - 1) * RE;
        if (perige < 156) {
            sfour = perige - 78;
            if (perige < 98) sfour = 20;
            qzms24 = Math.pow((120 - sfour) / RE, 4);
            sfour = sfour / RE + 1;
        }
        double pinvsq = 1 / posq;
        double tsi = 1 / (ao - sfour);
        eta = ao * ecco * tsi;
        double etasq = eta * eta;
        double eeta = ecco * eta;
        double psisq = Math.abs(1 - etasq);
        double coef = qzms24 * Math.pow(tsi, 4);
        double coef1 = coef / Math.pow(psisq, 3.5);
        double cc2 = coef1 * noUnkozai * (ao * (1 + 1.5 * etasq + eeta * (4 + etasq))
                + 0.375 * J2 * tsi / psisq * con41 * (8 + 3 * etasq * (8 + etasq)));
        cc1 = bstar * cc2;
        double cc3 = 0;
        if (ecco > 1e-4) cc3 = -2 * coef * tsi * J3OJ2 * noUnkozai * sinio / ecco;
        x1mth2 = 1 - cosio2;
        cc4 = 2 * noUnkozai * coef1 * ao * omeosq * (eta * (2 + 0.5 * etasq) + ecco * (0.5 + 2 * etasq)
                - J2 * tsi / (ao * psisq) * (-3 * con41 * (1 - 2 * eeta + etasq * (1.5 - 0.5 * eeta))
                + 0.75 * x1mth2 * (2 * etasq - eeta * (1 + etasq)) * Math.cos(2 * argpo)));
        cc5 = 2 * coef1 * ao * omeosq * (1 + 2.75 * (etasq + eeta) + eeta * etasq);
        double cosio4 = cosio2 * cosio2;
        double temp1 = 1.5 * J2 * pinvsq * noUnkozai;
        double temp2 = 0.5 * temp1 * J2 * pinvsq;
        double temp3 = -0.46875 * J4 * pinvsq * pinvsq * noUnkozai;
        mdot = noUnkozai + 0.5 * temp1 * rteosq * con41 + 0.0625 * temp2 * rteosq * (13 - 78 * cosio2 + 137 * cosio4);
        argpdot = -0.5 * temp1 * con42 + 0.0625 * temp2 * (7 - 114 * cosio2 + 395 * cosio4)
                + temp3 * (3 - 36 * cosio2 + 49 * cosio4);
        double xhdot1 = -temp1 * cosio;
        nodedot = xhdot1 + (0.5 * temp2 * (4 - 19 * cosio2) + 2 * temp3 * (3 - 7 * cosio2)) * cosio;
        omgcof = bstar * cc3 * Math.cos(argpo);
        xmcof = ecco > 1e-4 ? -X2O3 * coef * bstar / eeta : 0;
        nodecf = 3.5 * omeosq * xhdot1 * cc1;
        t2cof = 1.5 * cc1;
        double den = Math.abs(cosio + 1) > 1.5e-12 ? 1 + cosio : 1.5e-12;
        xlcof = -0.25 * J3OJ2 * sinio * (3 + 5 * cosio) / den;
        aycof = -0.5 * J3OJ2 * sinio;
        delmo = Math.pow(1 + eta * Math.cos(mo), 3);
        sinmao = Math.sin(mo);
        x7thm1 = 7 * cosio2 - 1;
        if (!isimp) {
            double cc1sq = cc1 * cc1;
            d2 = 4 * ao * tsi * cc1sq;
            double temp = d2 * tsi * cc1 / 3;
            d3 = (17 * ao + sfour) * temp;
            d4 = 0.5 * temp * ao * tsi * (221 * ao + 31 * sfour) * cc1;
            t3cof = d2 + 2 * cc1sq;
            t4cof = 0.25 * (3 * d3 + cc1 * (12 * d2 + 10 * cc1sq));
            t5cof = 0.2 * (3 * d4 + 12 * cc1 * d3 + 6 * d2 * d2 + 15 * cc1sq * (2 * d2 + cc1sq));
        } else {
            d2 = d3 = d4 = t3cof = t4cof = t5cof = 0;
        }
    }

    /** Position (km) and velocity (km/s) in TEME, {x, y, z, vx, vy, vz}, at minutes after the epoch. */
    public double[] propagate(double tsince) {
        double t = tsince;
        double xmdf = mo + mdot * t;
        double argpdf = argpo + argpdot * t;
        double nodedf = nodeo + nodedot * t;
        double argpm = argpdf;
        double mm = xmdf;
        double t2 = t * t;
        double nodem = nodedf + nodecf * t2;
        double tempa = 1 - cc1 * t;
        double tempe = bstar * cc4 * t;
        double templ = t2cof * t2;
        if (!isimp) {
            double delomg = omgcof * t;
            double delmtemp = 1 + eta * Math.cos(xmdf);
            double delm = xmcof * (delmtemp * delmtemp * delmtemp - delmo);
            double temp = delomg + delm;
            mm = xmdf + temp;
            argpm = argpdf - temp;
            double t3 = t2 * t, t4 = t3 * t;
            tempa = tempa - d2 * t2 - d3 * t3 - d4 * t4;
            tempe = tempe + bstar * cc5 * (Math.sin(mm) - sinmao);
            templ = templ + t3cof * t3 + t4 * (t4cof + t * t5cof);
        }
        double nm = noUnkozai;
        double em = ecco;
        double inclm = inclo;
        if (nm <= 0) throw new Sgp4Exception(2, "mean motion below zero");
        double am = Math.pow(XKE / nm, X2O3) * tempa * tempa;
        nm = XKE / Math.pow(am, 1.5);
        em = em - tempe;
        if (em >= 1 || em < -0.001) throw new Sgp4Exception(1, "eccentricity out of range");
        if (em < 1e-6) em = 1e-6;
        mm = mm + noUnkozai * templ;
        double xlm = mm + argpm + nodem;
        nodem = nodem % TWO_PI;
        argpm = argpm % TWO_PI;
        xlm = xlm % TWO_PI;
        mm = (xlm - argpm - nodem) % TWO_PI;

        double sinim = Math.sin(inclm), cosim = Math.cos(inclm);
        double ep = em, xincp = inclm, argpp = argpm, nodep = nodem, mp = mm;

        // long-period periodics
        double axnl = ep * Math.cos(argpp);
        double temp = 1 / (am * (1 - ep * ep));
        double aynl = ep * Math.sin(argpp) + temp * aycof;
        double xl = mp + argpp + nodep + temp * xlcof * axnl;

        // Kepler's equation
        double u = (xl - nodep) % TWO_PI;
        double eo1 = u, tem5 = 9999.9, sineo1 = 0, coseo1 = 0;
        for (int ktr = 1; Math.abs(tem5) >= 1e-12 && ktr <= 10; ktr++) {
            sineo1 = Math.sin(eo1);
            coseo1 = Math.cos(eo1);
            tem5 = 1 - coseo1 * axnl - sineo1 * aynl;
            tem5 = (u - aynl * coseo1 + axnl * sineo1 - eo1) / tem5;
            if (Math.abs(tem5) >= 0.95) tem5 = tem5 > 0 ? 0.95 : -0.95;
            eo1 += tem5;
        }

        // short-period preliminary quantities
        double ecose = axnl * coseo1 + aynl * sineo1;
        double esine = axnl * sineo1 - aynl * coseo1;
        double el2 = axnl * axnl + aynl * aynl;
        double pl = am * (1 - el2);
        if (pl < 0) throw new Sgp4Exception(4, "semi-latus rectum below zero");
        double rl = am * (1 - ecose);
        double rdotl = Math.sqrt(am) * esine / rl;
        double rvdotl = Math.sqrt(pl) / rl;
        double betal = Math.sqrt(1 - el2);
        temp = esine / (1 + betal);
        double sinu = am / rl * (sineo1 - aynl - axnl * temp);
        double cosu = am / rl * (coseo1 - axnl + aynl * temp);
        double su = Math.atan2(sinu, cosu);
        double sin2u = (cosu + cosu) * sinu;
        double cos2u = 1 - 2 * sinu * sinu;
        temp = 1 / pl;
        double temp1 = 0.5 * J2 * temp;
        double temp2 = temp1 * temp;

        // short-period periodics
        double mrt = rl * (1 - 1.5 * temp2 * betal * con41) + 0.5 * temp1 * x1mth2 * cos2u;
        su = su - 0.25 * temp2 * x7thm1 * sin2u;
        double xnode = nodep + 1.5 * temp2 * cosim * sin2u;
        double xinc = xincp + 1.5 * temp2 * cosim * sinim * cos2u;
        double mvt = rdotl - nm * temp1 * x1mth2 * sin2u / XKE;
        double rvdot = rvdotl + nm * temp1 * (x1mth2 * cos2u + 1.5 * con41) / XKE;

        double sinsu = Math.sin(su), cossu = Math.cos(su);
        double snod = Math.sin(xnode), cnod = Math.cos(xnode);
        double sini = Math.sin(xinc), cosi = Math.cos(xinc);
        double xmx = -snod * cosi, xmy = cnod * cosi;
        double ux = xmx * sinsu + cnod * cossu;
        double uy = xmy * sinsu + snod * cossu;
        double uz = sini * sinsu;
        double vx = xmx * cossu - cnod * sinsu;
        double vy = xmy * cossu - snod * sinsu;
        double vz = sini * cossu;

        if (mrt < 1) throw new Sgp4Exception(6, "satellite has decayed");
        double vkmpersec = RE * XKE / 60.0;
        return new double[]{
                mrt * ux * RE, mrt * uy * RE, mrt * uz * RE,
                (mvt * ux + rvdot * vx) * vkmpersec,
                (mvt * uy + rvdot * vy) * vkmpersec,
                (mvt * uz + rvdot * vz) * vkmpersec};
    }

    /** TEME position and velocity at a Unix time (millis). */
    public double[] at(long epochMillis) {
        return propagate((epochMillis - tle.epochMillis) / 60000.0);
    }
}
