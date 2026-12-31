package com.tallyproof.testkit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xssf.usermodel.*;
import org.apache.poi.xwpf.usermodel.XWPFDocument;

import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.Predicate;
import java.util.regex.*;

import static com.tallyproof.testkit.Data.*;

/**
 * Makes made-up test cases: source spreadsheets plus a report about them in which some figures
 * are planted wrong on purpose. The true value of every figure is worked out here, separately
 * from the engine, and saved in an answer key the checker never sees.
 */
public class TestGen {

    interface Calc { double at(Map<String, Object> ctx); }

    /** one number in a sentence */
    record Slot(String kind, Calc calc, Calc alt, String periodKey, String segKey, boolean change) { }
    /** one sentence type with several ways to say it */
    record Tmpl(String id, String[] says, Slot... slots) { }

    private final Random rnd;
    private final ObjectMapper json = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    public TestGen(long seed) { this.rnd = new Random(seed); }

    static final String[] Q = {"Q1", "Q2", "Q3", "Q4"};
    static final String[] MONTHS = {"January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"};
    static final String[] REGIONS = {"North", "South", "East", "West"};
    static final String[] CHANNELS = {"Search", "Social", "Email", "Video"};
    static final String[] PRODUCTS = {"Basic", "Plus", "Pro"};

    // ---------------------------------------------------------------- domains

    record Domain(String title, List<Data> tables, Map<String, Object> ctx, List<Tmpl> tmpls, String[] filler) { }

    private static String prevQ(String q) { return Q[Arrays.asList(Q).indexOf(q) - 1]; }
    private static String prevM(String m) { return MONTHS[Arrays.asList(MONTHS).indexOf(m) - 1]; }
    private static String s(Map<String, Object> c, String k) { return (String) c.get(k); }

    private Domain shop() {
        Data orders = new Data("orders", "order_id", "quarter", "region", "channel", "product", "order_value", "discount");
        Data cust = new Data("customers", "region", "quarter", "new_customers", "active_customers");
        int n = 250 + rnd.nextInt(350);
        double[] qGrowth = {1.0, 0.9 + rnd.nextDouble() * 0.3, 0.9 + rnd.nextDouble() * 0.35, 0.9 + rnd.nextDouble() * 0.4};
        Map<String, Double> pm = Map.of("Basic", 1.0, "Plus", 1.6, "Pro", 2.8);
        for (int i = 0; i < n; i++) {
            int qi = rnd.nextInt(4);
            String prod = PRODUCTS[rnd.nextInt(3)];
            double v = (20 + -Math.log(1 - rnd.nextDouble()) * 90) * pm.get(prod) * qGrowth[qi];
            v = Math.round(v * 100) / 100.0;
            orders.add("O-" + (1001 + i), Q[qi], REGIONS[rnd.nextInt(4)], rnd.nextDouble() < 0.6 ? "Online" : "Store", prod, v,
                    Math.round(v * (rnd.nextDouble() * 0.1) * 100) / 100.0);
        }
        for (String r : REGIONS) for (String q : Q) cust.add(r, q, 30 + rnd.nextInt(220), 400 + rnd.nextInt(2000));
        Map<String, Object> c = new HashMap<>();
        String P = Q[1 + rnd.nextInt(3)];
        List<String> regs = new ArrayList<>(List.of(REGIONS)); Collections.shuffle(regs, rnd);
        c.put("P", P); c.put("prev", prevQ(P)); c.put("R1", regs.get(0)); c.put("R2", regs.get(1));
        c.put("C", rnd.nextBoolean() ? "Online" : "Store"); c.put("Prod", PRODUCTS[rnd.nextInt(3)]);
        c.put("year", "2026");

        Calc sumP = x -> orders.sum("order_value", eq("quarter", s(x, "P")));
        Calc cntP = x -> orders.count(eq("quarter", s(x, "P")));
        Calc avgP = x -> orders.avg("order_value", eq("quarter", s(x, "P")));
        Calc medP = x -> orders.median("order_value", eq("quarter", s(x, "P")));
        Calc medChange = x -> pct(orders.median("order_value", eq("quarter", s(x, "prev"))), orders.median("order_value", eq("quarter", s(x, "P"))));
        Calc avgChange = x -> pct(orders.avg("order_value", eq("quarter", s(x, "prev"))), orders.avg("order_value", eq("quarter", s(x, "P"))));
        Calc shareR = x -> 100 * orders.sum("order_value", eq("quarter", s(x, "P")).and(eq("region", s(x, "R1")))) / orders.sum("order_value", eq("quarter", s(x, "P")));
        Calc maxP = x -> orders.max("order_value", eq("quarter", s(x, "P")));
        Calc minP = x -> orders.min("order_value", eq("quarter", s(x, "P")));
        Calc chShare = x -> 100 * orders.count(eq("quarter", s(x, "P")).and(eq("channel", s(x, "C")))) / orders.count(eq("quarter", s(x, "P")));
        Calc diffR = x -> orders.sum("order_value", eq("quarter", s(x, "P")).and(eq("region", s(x, "R1")))) - orders.sum("order_value", eq("quarter", s(x, "P")).and(eq("region", s(x, "R2"))));
        Calc newC = x -> cust.sum("new_customers", eq("quarter", s(x, "P")));
        Calc perNew = x -> orders.sum("order_value", eq("quarter", s(x, "P"))) / cust.sum("new_customers", eq("quarter", s(x, "P")));
        Calc qoq = x -> pct(orders.sum("order_value", eq("quarter", s(x, "prev"))), orders.sum("order_value", eq("quarter", s(x, "P"))));
        Calc avgR = x -> orders.avg("order_value", eq("quarter", s(x, "P")).and(eq("region", s(x, "R1"))));
        Calc medR = x -> orders.median("order_value", eq("quarter", s(x, "P")).and(eq("region", s(x, "R1"))));
        Calc cntProd = x -> orders.count(eq("quarter", s(x, "P")).and(eq("product", s(x, "Prod"))));
        Calc discShare = x -> 100 * orders.sum("discount", eq("quarter", s(x, "P"))) / orders.sum("order_value", eq("quarter", s(x, "P")));
        Calc custGrowth = x -> pct(cust.sum("new_customers", eq("quarter", s(x, "prev"))), cust.sum("new_customers", eq("quarter", s(x, "P"))));

        List<Tmpl> t = List.of(
            new Tmpl("total_sales", new String[]{"Total sales in {P} reached {s0}.", "{P} sales came to {s0} in total.", "In {P}, the shop sold goods worth {s0}."},
                new Slot("money", sumP, avgP, "P", null, false)),
            new Tmpl("order_count", new String[]{"We processed {s0} orders in {P}.", "The number of orders in {P} was {s0}.", "{P} saw {s0} orders."},
                new Slot("count", cntP, null, "P", null, false)),
            new Tmpl("avg_order", new String[]{"The average order value in {P} was {s0}.", "Orders in {P} averaged {s0} each.", "The mean order in {P} was worth {s0}."},
                new Slot("money2", avgP, medP, "P", null, false)),
            new Tmpl("median_change", new String[]{"Median order value {d0:rose|fell} {s0} to {s1} in {P}.", "The median order in {P} was {s1}, {d0:up|down} {s0} on {prev}."},
                new Slot("pct", medChange, avgChange, null, null, true), new Slot("money2", medP, avgP, "P", null, false)),
            new Tmpl("region_share", new String[]{"{R1} made up {s0} of {P} sales.", "{R1} accounted for {s0} of sales in {P}.", "The {R1} region's share of {P} sales was {s0}."},
                new Slot("pct", shareR, null, "P", "R1", false)),
            new Tmpl("largest_order", new String[]{"The largest single order in {P} was {s0}.", "The biggest order of {P} came to {s0}."},
                new Slot("money2", maxP, minP, "P", null, false)),
            new Tmpl("channel_share", new String[]{"{C} orders were {s0} of all orders in {P}.", "In {P}, {s0} of orders came through the {C} channel."},
                new Slot("pct", chShare, null, "P", null, false)),
            new Tmpl("region_gap", new String[]{"{R1} sales were {s0} higher than {R2} sales in {P}.", "In {P}, {R1} sold {s0} more than {R2}."},
                new Slot("money", diffR, null, "P", "R1", true)),
            new Tmpl("new_customers", new String[]{"We added {s0} new customers in {P}.", "New customers in {P} totalled {s0}."},
                new Slot("count", newC, null, "P", null, false)),
            new Tmpl("sales_per_new", new String[]{"Sales per new customer in {P} were {s0}.", "Sales per new customer came to {s0} in {P}."},
                new Slot("money2", perNew, null, "P", null, false)),
            new Tmpl("qoq", new String[]{"Total sales {d0:grew|fell} {s0} from {prev} to {P}.", "Compared with {prev}, {P} sales were {d0:up|down} {s0}."},
                new Slot("pct", qoq, null, null, null, true)),
            new Tmpl("region_avg", new String[]{"Orders from {R1} averaged {s0} in {P}.", "In {P}, the average {R1} order was {s0}."},
                new Slot("money2", avgR, medR, "P", "R1", false)),
            new Tmpl("product_count", new String[]{"{Prod} was ordered {s0} times in {P}.", "In {P}, {s0} orders were for {Prod}."},
                new Slot("count", cntProd, null, "P", null, false)),
            new Tmpl("discount_share", new String[]{"Discounts given in {P} came to {s0} of sales.", "In {P}, discounts were {s0} of order value."},
                new Slot("pct", discShare, null, "P", null, false)),
            new Tmpl("cust_growth", new String[]{"New customers {d0:rose|fell} {s0} from {prev} to {P}.", "Compared with {prev}, new customers were {d0:up|down} {s0} in {P}."},
                new Slot("pct", custGrowth, null, null, null, true))
        );
        return new Domain("{P} 2026 sales review", List.of(orders, cust), c, t,
                new String[]{"This note sums up how the shop did in {P} 2026.", "Repeat buyers drove most of the change.", "The next review is due after the quarter closes.", "Figures come from the order log and the customer list."});
    }

    private Domain pnl() {
        Data pnl = new Data("monthly", "month", "revenue", "cogs", "opex", "customers");
        Data yearly = new Data("yearly", "year", "revenue", "profit");
        double base = 800_000 + rnd.nextDouble() * 800_000;
        double total = 0;
        for (String m : MONTHS) {
            double rev = Math.round(base * (0.88 + rnd.nextDouble() * 0.24));
            pnl.add(m, rev, (double) Math.round(rev * (0.52 + rnd.nextDouble() * 0.1)), (double) Math.round(rev * (0.22 + rnd.nextDouble() * 0.1)),
                    (double) (2000 + rnd.nextInt(2000)));
            total += rev;
        }
        double rev26 = total;
        double[] ys = new double[6];
        ys[5] = rev26;
        for (int i = 4; i >= 0; i--) ys[i] = Math.round(ys[i + 1] / (1.04 + rnd.nextDouble() * 0.11));
        for (int i = 0; i < 6; i++) yearly.add((double) (2021 + i), ys[i], (double) Math.round(ys[i] * (0.06 + rnd.nextDouble() * 0.08)));
        Map<String, Object> c = new HashMap<>();
        int mi = 1 + rnd.nextInt(11);
        c.put("M", MONTHS[mi]); c.put("prevM", MONTHS[mi - 1]);
        int a = rnd.nextInt(6), b; do { b = rnd.nextInt(12); } while (Math.abs(b - a) < 2);
        c.put("M1", MONTHS[Math.min(a, b)]); c.put("M2", MONTHS[Math.max(a, b)]);
        int y0 = 2021 + rnd.nextInt(3);
        c.put("Y0", String.valueOf(y0)); c.put("Y1", "2026"); c.put("Y", String.valueOf(2023 + rnd.nextInt(4)));
        c.put("year", "2026");

        Predicate<Map<String, Object>> dummy = all();
        Calc revM = x -> pnl.one("revenue", eq("month", s(x, "M")));
        Calc gm = x -> 100 * (pnl.one("revenue", eq("month", s(x, "M"))) - pnl.one("cogs", eq("month", s(x, "M")))) / pnl.one("revenue", eq("month", s(x, "M")));
        Calc gmPrev = x -> 100 * (pnl.one("revenue", eq("month", s(x, "prevM"))) - pnl.one("cogs", eq("month", s(x, "prevM")))) / pnl.one("revenue", eq("month", s(x, "prevM")));
        Calc gmPP = x -> gm.at(x) - gmPrev.at(x);
        Calc gmPct = x -> pct(gmPrev.at(x), gm.at(x));
        Calc om = x -> 100 * (pnl.one("revenue", eq("month", s(x, "M"))) - pnl.one("cogs", eq("month", s(x, "M"))) - pnl.one("opex", eq("month", s(x, "M")))) / pnl.one("revenue", eq("month", s(x, "M")));
        Calc mom = x -> pct(pnl.one("revenue", eq("month", s(x, "prevM"))), pnl.one("revenue", eq("month", s(x, "M"))));
        Calc medRev = x -> pnl.median("revenue", dummy);
        Calc avgRev = x -> pnl.avg("revenue", dummy);
        Calc opexYear = x -> pnl.sum("opex", dummy);
        Calc avgOpex = x -> pnl.avg("opex", dummy);
        Calc medOpex = x -> pnl.median("opex", dummy);
        Calc perCust = x -> pnl.one("revenue", eq("month", s(x, "M"))) / pnl.one("customers", eq("month", s(x, "M")));
        Calc cagr = x -> 100 * (Math.pow(yearly.one("revenue", eq("year", Double.parseDouble(s(x, "Y1")))) / yearly.one("revenue", eq("year", Double.parseDouble(s(x, "Y0")))),
                1.0 / (Double.parseDouble(s(x, "Y1")) - Double.parseDouble(s(x, "Y0")))) - 1);
        Calc totalGrowth = x -> pct(yearly.one("revenue", eq("year", Double.parseDouble(s(x, "Y0")))), yearly.one("revenue", eq("year", Double.parseDouble(s(x, "Y1")))));
        Calc revY = x -> yearly.one("revenue", eq("year", Double.parseDouble(s(x, "Y"))));
        Calc pmY = x -> 100 * yearly.one("profit", eq("year", Double.parseDouble(s(x, "Y")))) / yearly.one("revenue", eq("year", Double.parseDouble(s(x, "Y"))));
        Calc maxRev = x -> pnl.max("revenue", dummy);
        Calc minRev = x -> pnl.min("revenue", dummy);
        Calc rangeRev = x -> {
            int i0 = Arrays.asList(MONTHS).indexOf(s(x, "M1")), i1 = Arrays.asList(MONTHS).indexOf(s(x, "M2"));
            return pnl.sum("revenue", in("month", Arrays.asList(MONTHS).subList(i0, i1 + 1)));
        };
        Calc yoy = x -> pct(yearly.one("revenue", eq("year", 2025.0)), yearly.one("revenue", eq("year", 2026.0)));

        List<Tmpl> t = List.of(
            new Tmpl("rev_month", new String[]{"Revenue in {M} was {s0}.", "{M} revenue came in at {s0}."}, new Slot("money", revM, null, "M", null, false)),
            new Tmpl("gm_month", new String[]{"Gross margin in {M} was {s0}.", "The gross margin for {M} stood at {s0}."}, new Slot("pct", gm, om, "M", null, false)),
            new Tmpl("gm_pp", new String[]{"Gross margin {d0:improved|narrowed} by {s0} percentage points from {prevM} to {M}.", "Gross margin was {d0:up|down} {s0} points in {M} compared with {prevM}."},
                new Slot("pts", gmPP, gmPct, null, null, true)),
            new Tmpl("om_month", new String[]{"Operating margin in {M} was {s0}.", "The operating margin for {M} came to {s0}."}, new Slot("pct", om, gm, "M", null, false)),
            new Tmpl("mom", new String[]{"Revenue {d0:rose|fell} {s0} from {prevM} to {M}.", "Compared with {prevM}, {M} revenue was {d0:up|down} {s0}."}, new Slot("pct", mom, null, null, null, true)),
            new Tmpl("median_rev", new String[]{"Median monthly revenue for the year was {s0}.", "The median month brought in {s0} of revenue."}, new Slot("money", medRev, avgRev, null, null, false)),
            new Tmpl("opex_year", new String[]{"Operating costs for the year totalled {s0}.", "Full-year operating costs came to {s0}."}, new Slot("money", opexYear, null, null, null, false)),
            new Tmpl("avg_opex", new String[]{"Average monthly operating costs were {s0}.", "Operating costs averaged {s0} a month."}, new Slot("money", avgOpex, medOpex, null, null, false)),
            new Tmpl("rev_per_cust", new String[]{"Revenue per customer in {M} was {s0}.", "In {M}, each customer brought in {s0} of revenue."}, new Slot("money2", perCust, null, "M", null, false)),
            new Tmpl("cagr", new String[]{"Revenue grew at a compound annual rate of {s0} from {Y0} to {Y1}.", "From {Y0} to {Y1}, revenue grew at {s0} a year, compounded."}, new Slot("pct", cagr, totalGrowth, null, null, false)),
            new Tmpl("rev_year", new String[]{"Revenue for {Y} was {s0}.", "{Y} revenue reached {s0}."}, new Slot("money", revY, null, "Y", null, false)),
            new Tmpl("pm_year", new String[]{"Profit margin in {Y} was {s0}.", "In {Y}, the profit margin came to {s0}."}, new Slot("pct", pmY, null, "Y", null, false)),
            new Tmpl("best_month", new String[]{"The best month of the year brought in {s0} of revenue.", "Revenue peaked at {s0} in a single month."}, new Slot("money", maxRev, minRev, null, null, false)),
            new Tmpl("range_rev", new String[]{"Revenue from {M1} to {M2} added up to {s0}.", "Between {M1} and {M2}, revenue totalled {s0}."}, new Slot("money", rangeRev, null, null, null, false)),
            new Tmpl("yoy", new String[]{"Revenue for 2026 was {d0:up|down} {s0} on 2025.", "Full-year revenue {d0:grew|fell} {s0} from 2025 to 2026."}, new Slot("pct", yoy, null, null, null, true))
        );
        return new Domain("Finance update for 2026", List.of(pnl, yearly), c, t,
                new String[]{"This update covers the 2026 accounts.", "All figures are before tax.", "The board will review these numbers next month.", "Costs stayed under control for most of the year."});
    }

    private Domain ads() {
        Data camp = new Data("campaigns", "campaign", "channel", "month", "spend", "clicks", "signups");
        int n = 30 + rnd.nextInt(25);
        String[] months6 = Arrays.copyOf(MONTHS, 6);
        Map<String, Double> conv = new HashMap<>();
        for (String ch : CHANNELS) conv.put(ch, 0.01 + rnd.nextDouble() * 0.05);
        for (int i = 0; i < n; i++) {
            String ch = CHANNELS[i < 8 ? i % 4 : rnd.nextInt(4)];
            String mo = months6[i < 12 ? i % 6 : rnd.nextInt(6)];
            double spend = 800 + rnd.nextInt(8200);
            double clicks = Math.round(spend * (0.8 + rnd.nextDouble() * 2.2));
            double sign = Math.max(1, Math.round(clicks * conv.get(ch) * (0.7 + rnd.nextDouble() * 0.6)));
            camp.add("C-" + (101 + i), ch, mo, spend, clicks, sign);
        }
        Map<String, Object> c = new HashMap<>();
        List<String> chs = new ArrayList<>(List.of(CHANNELS)); Collections.shuffle(chs, rnd);
        c.put("Ch", chs.get(0)); c.put("Ch1", chs.get(1)); c.put("Ch2", chs.get(2));
        int mi = 1 + rnd.nextInt(5);
        c.put("M", months6[mi]); c.put("prevM", months6[mi - 1]);
        c.put("year", "2026");
        Predicate<Map<String, Object>> any = all();
        Calc spendAll = x -> camp.sum("spend", any);
        Calc signCh = x -> camp.sum("signups", eq("channel", s(x, "Ch")));
        Calc convCh = x -> 100 * camp.sum("signups", eq("channel", s(x, "Ch"))) / camp.sum("clicks", eq("channel", s(x, "Ch")));
        Calc cpsCh = x -> camp.sum("spend", eq("channel", s(x, "Ch"))) / camp.sum("signups", eq("channel", s(x, "Ch")));
        Calc shareCh = x -> 100 * camp.sum("spend", eq("channel", s(x, "Ch"))) / camp.sum("spend", any);
        Calc medSpend = x -> camp.median("spend", any);
        Calc avgSpend = x -> camp.avg("spend", any);
        Calc signMom = x -> pct(camp.sum("signups", eq("month", s(x, "prevM"))), camp.sum("signups", eq("month", s(x, "M"))));
        Calc cnt = x -> camp.count(any);
        Calc avgClicksCh = x -> camp.avg("clicks", eq("channel", s(x, "Ch")));
        Calc medClicksCh = x -> camp.median("clicks", eq("channel", s(x, "Ch")));
        Calc diffSpend = x -> camp.sum("spend", eq("channel", s(x, "Ch1"))) - camp.sum("spend", eq("channel", s(x, "Ch2")));
        Calc convM = x -> 100 * camp.sum("signups", eq("month", s(x, "M"))) / camp.sum("clicks", eq("month", s(x, "M")));
        Calc convPrev = x -> 100 * camp.sum("signups", eq("month", s(x, "prevM"))) / camp.sum("clicks", eq("month", s(x, "prevM")));
        Calc convPP = x -> convM.at(x) - convPrev.at(x);
        Calc convPct = x -> pct(convPrev.at(x), convM.at(x));
        Calc clicksM = x -> camp.sum("clicks", eq("month", s(x, "M")));
        Calc maxSpend = x -> camp.max("spend", any);
        Calc minSpend = x -> camp.min("spend", any);
        Calc cpcAll = x -> camp.sum("spend", any) / camp.sum("clicks", any);

        List<Tmpl> t = List.of(
            new Tmpl("spend_total", new String[]{"Total ad spend from January to June came to {s0}.", "Ad spend across all campaigns totalled {s0}."}, new Slot("money", spendAll, null, null, null, false)),
            new Tmpl("signups_ch", new String[]{"{Ch} brought in {s0} sign-ups.", "{Ch} campaigns produced {s0} sign-ups in total."}, new Slot("count", signCh, null, null, "Ch", false)),
            new Tmpl("conv_ch", new String[]{"The conversion rate for {Ch} was {s0}.", "{Ch} turned {s0} of clicks into sign-ups."}, new Slot("pct", convCh, null, null, "Ch", false)),
            new Tmpl("cps_ch", new String[]{"Cost per sign-up on {Ch} was {s0}.", "Each {Ch} sign-up cost {s0}."}, new Slot("money2", cpsCh, null, null, "Ch", false)),
            new Tmpl("share_ch", new String[]{"{Ch} took {s0} of total spend.", "{Ch}'s share of ad spend was {s0}."}, new Slot("pct", shareCh, null, null, "Ch", false)),
            new Tmpl("median_spend", new String[]{"The median campaign spent {s0}.", "Median spend per campaign was {s0}."}, new Slot("money", medSpend, avgSpend, null, null, false)),
            new Tmpl("signup_mom", new String[]{"Sign-ups {d0:rose|fell} {s0} from {prevM} to {M}.", "Compared with {prevM}, sign-ups in {M} were {d0:up|down} {s0}."}, new Slot("pct", signMom, null, null, null, true)),
            new Tmpl("count", new String[]{"We ran {s0} campaigns in total.", "In all, {s0} campaigns ran from January to June."}, new Slot("count", cnt, null, null, null, false)),
            new Tmpl("avg_clicks_ch", new String[]{"{Ch} campaigns averaged {s0} clicks.", "The average {Ch} campaign got {s0} clicks."}, new Slot("count1", avgClicksCh, medClicksCh, null, "Ch", false)),
            new Tmpl("diff_spend", new String[]{"{Ch1} spend was {s0} more than {Ch2} spend.", "We spent {s0} more on {Ch1} than on {Ch2}."}, new Slot("money", diffSpend, null, null, "Ch1", true)),
            new Tmpl("conv_pp", new String[]{"The overall conversion rate {d0:rose|fell} by {s0} points from {prevM} to {M}.", "Overall conversion was {d0:up|down} {s0} percentage points in {M} compared with {prevM}."},
                new Slot("pts", convPP, convPct, null, null, true)),
            new Tmpl("clicks_month", new String[]{"Campaigns in {M} drew {s0} clicks.", "{M} brought {s0} clicks across all channels."}, new Slot("count", clicksM, null, "M", null, false)),
            new Tmpl("max_spend", new String[]{"The most expensive campaign cost {s0}.", "Our biggest single campaign spent {s0}."}, new Slot("money", maxSpend, minSpend, null, null, false)),
            new Tmpl("cpc", new String[]{"Across all campaigns, the cost per click was {s0}.", "Overall cost per click came to {s0}."}, new Slot("money2", cpcAll, null, null, null, false))
        );
        return new Domain("Marketing results, January to June 2026", List.of(camp), c, t,
                new String[]{"This report covers paid campaigns run from January to June 2026.", "Spend is shown before agency fees.", "We plan to shift budget toward the best channels next quarter.", "Click counts come from the ad platforms."});
    }

    static double pct(double from, double to) { return 100 * (to - from) / Math.abs(from); }

    // ---------------------------------------------------------------- writing numbers

    record Written(String text, double value, double halfStep) { }

    private Written write(String kind, double v, String cur) {
        double a = Math.abs(v);
        switch (kind) {
            case "pct": { int d = rnd.nextInt(4) == 0 ? 0 : 1; return new Written(fmt(a, d) + "%", round(a, d), 0.5 * Math.pow(10, -d)); }
            case "pts": return new Written(fmt(a, 1), round(a, 1), 0.05);
            case "count": return new Written(group(round(a, 0), 0), round(a, 0), 0.5);
            case "count1": return new Written(group(round(a, 0), 0), round(a, 0), 0.5);
            case "money2": {
                int d = a >= 1000 ? 0 : 2;
                return new Written(cur + group(round(a, d), d), round(a, d), 0.5 * Math.pow(10, -d));
            }
            default: { // money
                int style = rnd.nextInt(3);
                if (a >= 1_000_000 && style > 0) {
                    double m = round(a / 1e6, 2);
                    return new Written(cur + fmt(m, 2) + (style == 1 ? "M" : " million"), m * 1e6, 0.005e6);
                }
                if (a >= 10_000 && style == 1) {
                    double k = round(a / 1e3, 1);
                    return new Written(cur + fmt(k, 1) + "k", k * 1e3, 0.05e3);
                }
                return new Written(cur + group(round(a, 0), 0), round(a, 0), 0.5);
            }
        }
    }

    private static double round(double v, int d) { return new BigDecimal(v).setScale(d, RoundingMode.HALF_UP).doubleValue(); }
    private static String fmt(double v, int d) { return new BigDecimal(v).setScale(d, RoundingMode.HALF_UP).toPlainString(); }
    private static String group(double v, int d) {
        String p = fmt(v, d);
        String ip = p.contains(".") ? p.substring(0, p.indexOf('.')) : p, fp = p.contains(".") ? p.substring(p.indexOf('.')) : "";
        StringBuilder b = new StringBuilder(ip);
        for (int i = b.length() - 3; i > 0; i -= 3) b.insert(i, ',');
        return b + fp;
    }

    /** rewrite a written number with a new value but the same style */
    private Written restyle(Written like, String kind, double v, String cur) {
        String t = like.text;
        double a = Math.abs(v);
        if (t.endsWith("%")) { int d = t.contains(".") ? 1 : 0; return new Written(fmt(a, d) + "%", round(a, d), like.halfStep); }
        if (t.endsWith(" million") || t.endsWith("M")) { double m = round(a / 1e6, 2); return new Written(cur + fmt(m, 2) + (t.endsWith("M") ? "M" : " million"), m * 1e6, like.halfStep); }
        if (t.endsWith("k")) { double k = round(a / 1e3, 1); return new Written(cur + fmt(k, 1) + "k", k * 1e3, like.halfStep); }
        int d = t.contains(".") ? t.length() - t.indexOf('.') - 1 : 0;
        String c = kind.startsWith("money") ? cur : "";
        return new Written(c + group(round(a, d), d), round(a, d), like.halfStep);
    }

    private Written transpose(Written w, String cur) {
        String t = w.text;
        List<Integer> spots = new ArrayList<>();
        for (int i = 0; i + 1 < t.length(); i++)
            if (Character.isDigit(t.charAt(i)) && Character.isDigit(t.charAt(i + 1)) && t.charAt(i) != t.charAt(i + 1)) spots.add(i);
        if (spots.isEmpty()) return null;
        int i = spots.get(rnd.nextInt(spots.size()));
        String nt = t.substring(0, i) + t.charAt(i + 1) + t.charAt(i) + t.substring(i + 2);
        if (nt.matches(".*?[^0-9.,]0\\d.*") || nt.matches("^0\\d.*")) return null; // no leading zero
        double val = parseWritten(nt);
        return new Written(nt, val, w.halfStep);
    }

    private static double parseWritten(String t) {
        Matcher m = Pattern.compile("(-?[\\d,]+(?:\\.\\d+)?)").matcher(t);
        m.find();
        double v = Double.parseDouble(m.group(1).replace(",", ""));
        if (t.endsWith("M") || t.endsWith(" million")) v *= 1e6;
        else if (t.endsWith("k")) v *= 1e3;
        return v;
    }

    // ---------------------------------------------------------------- one case

    public Map<String, Object> makeCase(Path dir, String id, int domainNo, String sheetFmt, String reportFmt, double errorRate) throws Exception {
        Domain d = switch (domainNo % 3) { case 0 -> shop(); case 1 -> pnl(); default -> ads(); };
        String cur = rnd.nextBoolean() ? "$" : "€";
        Map<String, Object> ctx = d.ctx;
        List<Tmpl> pick = new ArrayList<>(d.tmpls);
        Collections.shuffle(pick, rnd);
        pick = pick.subList(0, 8 + rnd.nextInt(4));

        List<String> paragraphs = new ArrayList<>();
        List<Map<String, Object>> key = new ArrayList<>();
        paragraphs.add(fill(d.title, ctx));
        List<String> para = new ArrayList<>();
        para.add(fill(d.filler[0], ctx));
        int planted = 0, totalSlots = pick.stream().mapToInt(x -> x.slots.length).sum();
        int fillerAt = 1;
        for (Tmpl t : pick) {
            // diff templates must read as a positive gap: swap the two names if needed
            for (Slot sl : t.slots) if (sl.segKey != null && sl.change) {
                if (sl.calc.at(ctx) < 0) {
                    String k1 = sl.segKey, k2 = k1.equals("R1") ? "R2" : "Ch2";
                    Object tmp = ctx.get(k1); ctx.put(k1, ctx.get(k2)); ctx.put(k2, tmp);
                }
            }
            String say = t.says[rnd.nextInt(t.says.length)];
            String sentence = say;
            List<Map<String, Object>> sentKeys = new ArrayList<>();
            for (int i = 0; i < t.slots.length; i++) {
                Slot sl = t.slots[i];
                double truth = sl.calc.at(ctx);
                Written w = write(sl.kind, truth, cur);
                String error = null;
                boolean flipSign = false;
                boolean wantError = rnd.nextDouble() < errorRate || (planted < 2 && key.size() + sentKeys.size() >= totalSlots - 3);
                if (wantError) {
                    List<String> kinds = new ArrayList<>(List.of("off", "off", "transposed", "near_miss"));
                    if (sl.periodKey != null) kinds.add("wrong_period");
                    if (sl.segKey != null && !sl.change) kinds.add("wrong_segment");
                    if (sl.alt != null) { kinds.add("wrong_measure"); kinds.add("wrong_measure"); }
                    if (sl.change && say.contains("{d" + i + ":")) kinds.add("sign_flip");
                    Collections.shuffle(kinds, rnd);
                    for (String k : kinds) {
                        Written bad = switch (k) {
                            case "off" -> restyle(w, sl.kind, truth * (1 + (rnd.nextBoolean() ? 1 : -1) * (0.04 + rnd.nextDouble() * 0.21)), cur);
                            case "transposed" -> transpose(w, cur);
                            case "near_miss" -> restyle(w, sl.kind, Math.abs(truth) + (rnd.nextBoolean() ? 1 : -1) * w.halfStep * (3 + rnd.nextInt(4)), cur);
                            case "wrong_period" -> otherValue(sl, ctx, sl.periodKey, w, cur);
                            case "wrong_segment" -> otherValue(sl, ctx, sl.segKey, w, cur);
                            case "wrong_measure" -> restyle(w, sl.kind, sl.alt.at(ctx), cur);
                            case "sign_flip" -> Math.abs(truth) > 0.5 ? w : null;
                            default -> null;
                        };
                        if (bad == null) continue;
                        if (k.equals("sign_flip")) { error = k; flipSign = true; break; }
                        if (Math.abs(bad.value - Math.abs(truth)) > 1.6 * w.halfStep && bad.value > 0) { w = bad; error = k; break; }
                    }
                }
                // direction word follows the true sign, unless the planted error flips it
                Matcher dm = Pattern.compile("\\{d" + i + ":([^|}]+)\\|([^}]+)}").matcher(sentence);
                if (dm.find()) {
                    boolean up = truth >= 0;
                    if (flipSign) up = !up;
                    sentence = sentence.substring(0, dm.start()) + (up ? dm.group(1) : dm.group(2)) + sentence.substring(dm.end());
                }
                sentence = sentence.replace("{s" + i + "}", w.text);
                Map<String, Object> k = new LinkedHashMap<>();
                k.put("written", w.text);
                k.put("number", w.text.replaceAll("^[^0-9-]*", "").replaceAll("(%|k|M| million)$", ""));
                k.put("correct", error == null);
                k.put("error", error);
                k.put("true_value", truth);
                k.put("kind", t.id);
                sentKeys.add(k);
                if (error != null) planted++;
            }
            sentence = fill(sentence, ctx);
            sentence = Character.toUpperCase(sentence.charAt(0)) + sentence.substring(1);
            for (Map<String, Object> k : sentKeys) { k.put("sentence", sentence); key.add(k); }
            para.add(sentence);
            if (para.size() >= 3 + rnd.nextInt(2)) {
                if (fillerAt < d.filler.length && rnd.nextBoolean()) para.add(fill(d.filler[fillerAt++], ctx));
                paragraphs.add(String.join(" ", para));
                para = new ArrayList<>();
            }
        }
        if (fillerAt < d.filler.length) para.add(fill(d.filler[fillerAt], ctx));
        if (!para.isEmpty()) paragraphs.add(String.join(" ", para));

        Path caseDir = dir.resolve("cases").resolve(id);
        Files.createDirectories(caseDir);
        writeSheets(caseDir, d.tables, sheetFmt);
        writeReport(caseDir.resolve("report." + reportFmt), paragraphs, reportFmt);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("case", id);
        out.put("report", "report." + reportFmt);
        out.put("figures", key);
        Path keys = dir.resolve("answer-keys");
        Files.createDirectories(keys);
        json.writeValue(keys.resolve(id + ".json").toFile(), out);
        return out;
    }

    private Written otherValue(Slot sl, Map<String, Object> ctx, String keyName, Written like, String cur) {
        Object orig = ctx.get(keyName);
        List<String> pool = switch (keyName) {
            case "P" -> List.of(Q);
            case "M", "prevM" -> List.of(MONTHS).subList(0, ctx.containsKey("Ch") ? 6 : 12);
            case "Y" -> List.of("2021", "2022", "2023", "2024", "2025", "2026");
            case "R1", "R2" -> List.of(REGIONS);
            case "Ch", "Ch1", "Ch2" -> List.of(CHANNELS);
            default -> List.of();
        };
        List<String> others = new ArrayList<>(pool);
        others.remove(orig);
        if (others.isEmpty()) return null;
        String o = others.get(rnd.nextInt(others.size()));
        ctx.put(keyName, o);
        try { return restyle(like, sl.kind, sl.calc.at(ctx), cur); }
        catch (RuntimeException e) { return null; }
        finally { ctx.put(keyName, orig); }
    }

    private static String fill(String s, Map<String, Object> ctx) {
        for (Map.Entry<String, Object> e : ctx.entrySet()) s = s.replace("{" + e.getKey() + "}", String.valueOf(e.getValue()));
        return s;
    }

    private void writeSheets(Path dir, List<Data> tables, String fmt) throws Exception {
        if (fmt.equals("csv")) {
            for (Data t : tables) {
                StringBuilder b = new StringBuilder(String.join(",", t.cols)).append('\n');
                for (Map<String, Object> r : t.rows) {
                    List<String> cells = new ArrayList<>();
                    for (String c : t.cols) cells.add(cell(r.get(c)));
                    b.append(String.join(",", cells)).append('\n');
                }
                Files.writeString(dir.resolve(t.name + ".csv"), b.toString(), StandardCharsets.UTF_8);
            }
            return;
        }
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            for (Data t : tables) {
                XSSFSheet sh = wb.createSheet(t.name);
                XSSFRow h = sh.createRow(0);
                for (int i = 0; i < t.cols.size(); i++) h.createCell(i).setCellValue(header(t.cols.get(i)));
                int ri = 1;
                for (Map<String, Object> r : t.rows) {
                    XSSFRow row = sh.createRow(ri++);
                    for (int i = 0; i < t.cols.size(); i++) {
                        Object v = r.get(t.cols.get(i));
                        if (v instanceof Number num) row.createCell(i).setCellValue(num.doubleValue());
                        else row.createCell(i).setCellValue(String.valueOf(v));
                    }
                }
            }
            try (OutputStream o = Files.newOutputStream(dir.resolve("source.xlsx"))) { wb.write(o); }
        }
    }

    /** Excel files get friendlier headers, like a person would type them */
    private static String header(String c) {
        return switch (c) {
            case "order_value" -> "Order value";
            case "new_customers" -> "New customers";
            case "active_customers" -> "Active customers";
            case "cogs" -> "COGS";
            case "opex" -> "Opex";
            default -> Character.toUpperCase(c.charAt(0)) + c.substring(1).replace('_', ' ');
        };
    }

    private static String cell(Object v) {
        if (v instanceof Double d) return d == Math.rint(d) ? String.valueOf(d.longValue()) : BigDecimal.valueOf(d).toPlainString();
        return String.valueOf(v);
    }

    private void writeReport(Path f, List<String> paragraphs, String fmt) throws Exception {
        switch (fmt) {
            case "txt" -> Files.writeString(f, String.join("\n\n", paragraphs) + "\n", StandardCharsets.UTF_8);
            case "docx" -> {
                try (XWPFDocument d = new XWPFDocument(); OutputStream o = Files.newOutputStream(f)) {
                    boolean first = true;
                    for (String p : paragraphs) {
                        var run = d.createParagraph().createRun();
                        run.setText(p);
                        if (first) { run.setBold(true); first = false; }
                    }
                    d.write(o);
                }
            }
            case "pdf" -> {
                try (PDDocument doc = new PDDocument()) {
                    PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
                    float size = 11, lead = 15, margin = 60, width = 595 - 2 * margin;
                    PDPage page = new PDPage();
                    doc.addPage(page);
                    PDPageContentStream cs = new PDPageContentStream(doc, page);
                    float y = 760;
                    for (String p : paragraphs) {
                        List<String> lines = wrap(p, font, size, width);
                        for (String line : lines) {
                            if (y < 70) { cs.close(); page = new PDPage(); doc.addPage(page); cs = new PDPageContentStream(doc, page); y = 760; }
                            cs.beginText(); cs.setFont(font, size); cs.newLineAtOffset(margin, y); cs.showText(line); cs.endText();
                            y -= lead;
                        }
                        y -= lead;
                    }
                    cs.close();
                    doc.save(f.toFile());
                }
            }
            default -> throw new IllegalArgumentException(fmt);
        }
    }

    private static List<String> wrap(String text, PDType1Font font, float size, float width) throws Exception {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String w : text.split(" ")) {
            String trial = line.isEmpty() ? w : line + " " + w;
            if (font.getStringWidth(trial) / 1000 * size > width && !line.isEmpty()) { out.add(line.toString()); line = new StringBuilder(w); }
            else line = new StringBuilder(trial);
        }
        if (!line.isEmpty()) out.add(line.toString());
        return out;
    }

    /** Make n cases in dir/cases, with answer keys in dir/answer-keys. */
    public static void generate(Path dir, int n, long seed, double errorRate) throws Exception {
        TestGen g = new TestGen(seed);
        int planted = 0, total = 0;
        String[] reportFmts = {"txt", "docx", "pdf"};
        for (int i = 0; i < n; i++) {
            String id = String.format("case%02d", i + 1);
            Map<String, Object> c = g.makeCase(dir, id, i, i % 10 < 7 ? "xlsx" : "csv", reportFmts[i % 3], errorRate);
            @SuppressWarnings("unchecked") List<Map<String, Object>> figs = (List<Map<String, Object>>) c.get("figures");
            total += figs.size();
            planted += figs.stream().filter(x -> !(Boolean) x.get("correct")).count();
        }
        System.out.println("Made " + n + " test cases with " + total + " figures, " + planted + " planted wrong, in " + dir.toAbsolutePath());
    }
}
