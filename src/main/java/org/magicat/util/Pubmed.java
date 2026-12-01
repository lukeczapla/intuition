package org.magicat.util;

import com.google.common.collect.Lists;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Replaces Python pubmed.py to query terms and return top number of hits by date (most recent)
 */
public class Pubmed {

    public boolean relevance = false;
    private long lastmillis = -1;
    private static long delay = 200L;

    public List<Integer> getIds(String term, int count) {
        List<Integer> ids = new ArrayList<>();
        try {
            DocumentBuilderFactory builderFactory = DocumentBuilderFactory.newInstance();
            builderFactory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            DocumentBuilder builder = builderFactory.newDocumentBuilder();
            long currentmillis = System.currentTimeMillis();
            while (currentmillis - lastmillis < delay) {
                currentmillis = System.currentTimeMillis();
            }
            lastmillis = currentmillis;
            var connection = URI.create("https://eutils.ncbi.nlm.nih.gov/entrez/eutils/esearch.fcgi?db=pubmed&term=" + URLEncoder.encode(term, StandardCharsets.UTF_8)+ "&retmax=" + count + "&sort=" + (relevance ? "relevance" : "date")).toURL().openConnection();
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(30000);
            Document document;
            try (var input = connection.getInputStream()) {
                document = builder.parse(input);
            }
            if (!"eSearchResult".equals(document.getDocumentElement().getTagName())
                    || document.getElementsByTagName("ERROR").getLength() > 0) {
                throw new IOException("Invalid PubMed search response");
            }
            XPath xPath = XPathFactory.newDefaultInstance().newXPath();
            NodeList nodeList = (NodeList) xPath.compile("//Id").evaluate(document, XPathConstants.NODESET);
            for (int i = 0; i < nodeList.getLength(); i++) {
                Node n = nodeList.item(i);
                ids.add(Integer.parseInt(n.getTextContent()));
            }
        } catch (IOException | ParserConfigurationException | SAXException | XPathExpressionException e) {
            throw new IllegalStateException("PubMed ID search failed", e);
        }
        return ids;
    }

    public String getXML(List<Integer> ids) {
        StringBuilder xmlData = new StringBuilder();
        List<List<Integer>> partitions = Lists.partition(ids,200);
        int retries = 0;
        for (int count = 0; count < partitions.size(); count++) {
            List<Integer> items = partitions.get(count);
            StringBuilder idList = new StringBuilder();
            for (int i = 0; i < items.size(); i++) {
                idList.append(items.get(i)).append(i != items.size() - 1 ? "," : "");
            }
            String url = "https://eutils.ncbi.nlm.nih.gov/entrez/eutils/efetch.fcgi?db=pubmed&id=" + idList + "&rettype=xml";
            try {
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(new URI(url))
                        .timeout(Duration.of(10, ChronoUnit.SECONDS))
                        .GET()
                        .build();
                HttpClient client = HttpClient.newBuilder().build();
                long currentmillis = System.currentTimeMillis();
                while (currentmillis - lastmillis < delay) {
                    currentmillis = System.currentTimeMillis();
                }
                lastmillis = currentmillis;
                HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() != 200) throw new IOException("PubMed returned HTTP " + response.statusCode());
                String result = response.body();

                String open = "<PubmedArticleSet>";
                String close = "</PubmedArticleSet>";
                int start = result.indexOf(open);
                int end = result.lastIndexOf(close);
                if (start < 0 || end < start + open.length()) throw new IOException("Incomplete PubMed XML response");
                if (count == 0) xmlData.append(result, 0, start + open.length());
                xmlData.append(result, start + open.length(), end);
                if (count == partitions.size() - 1) xmlData.append(close);
                retries = 0;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("PubMed retrieval interrupted", e);
            } catch (URISyntaxException | IOException e) {
                if (++retries >= 3) throw new IllegalStateException("PubMed retrieval failed after three attempts", e);
                count--;
            }
        }
        return xmlData.toString();
    }

}
