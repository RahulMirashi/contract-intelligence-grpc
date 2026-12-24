package io.github.rahulmirashi.contracts;

import com.google.protobuf.ByteString;
import io.github.rahulmirashi.contracts.v1.ExtractedDocument;
import io.github.rahulmirashi.contracts.v1.ExtractedPage;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;

final class PdfIngestor {
    static final int MAX_BYTES = 8 * 1024 * 1024;
    static final int MAX_PAGES = 100;
    static final int MAX_CHARS = 500_000;

    private PdfIngestor() {}

    static ExtractedDocument extract(ByteString bytes) {
        if (bytes.isEmpty()) {
            throw Status.INVALID_ARGUMENT.withDescription("Provide a PDF.").asRuntimeException();
        }
        if (bytes.size() > MAX_BYTES) {
            throw Status.RESOURCE_EXHAUSTED.withDescription("PDF exceeds 8 MiB.").asRuntimeException();
        }

        try (var document = Loader.loadPDF(bytes.toByteArray())) {
            if (document.isEncrypted()) throw encrypted();
            int count = document.getNumberOfPages();
            if (count > MAX_PAGES) {
                throw Status.RESOURCE_EXHAUSTED.withDescription("PDF exceeds 100 pages.").asRuntimeException();
            }
            var pageWriter = new PageWriter(count);
            var stripper = new PDFTextStripper() {
                @Override
                protected void startPage(PDPage page) throws IOException {
                    super.startPage(page);
                    pageWriter.selectPage(getCurrentPageNo());
                }
            };
            stripper.setSortByPosition(true);
            stripper.setLineSeparator("\n");
            stripper.writeText(document, pageWriter);
            return pageWriter.result();
        } catch (InvalidPasswordException e) {
            throw encrypted();
        } catch (IOException | IllegalArgumentException e) {
            throw Status.INVALID_ARGUMENT.withDescription("Cannot read PDF. Check the file format.").asRuntimeException();
        }
    }

    private static StatusRuntimeException encrypted() {
        return Status.FAILED_PRECONDITION.withDescription("Encrypted PDFs are unsupported.").asRuntimeException();
    }

    // PDFBox may skip pages without content streams. Allocate their slots up front.
    static final class PageWriter extends Writer {
        private final List<StringBuilder> pages = new ArrayList<>();
        private int index;
        private int remaining = MAX_CHARS;

        PageWriter(int count) {
            for (int i = 0; i < count; i++) pages.add(new StringBuilder());
        }

        void selectPage(int number) {
            index = number - 1;
        }

        @Override
        public void write(char[] chars, int offset, int length) {
            if (length > remaining) {
                throw Status.RESOURCE_EXHAUSTED.withDescription("Extracted text exceeds the limit.").asRuntimeException();
            }
            remaining -= length;
            pages.get(index).append(chars, offset, length);
        }

        @Override public void flush() {}
        @Override public void close() {}

        ExtractedDocument result() {
            var result = ExtractedDocument.newBuilder();
            boolean foundText = false;
            for (int i = 0; i < pages.size(); i++) {
                String text = pages.get(i).toString().strip();
                foundText |= !text.isBlank();
                result.addPages(ExtractedPage.newBuilder().setPageNumber(i + 1).setText(text));
            }
            if (!foundText) {
                throw Status.FAILED_PRECONDITION.withDescription(
                        "No extractable text. Scanned documents may need OCR.").asRuntimeException();
            }
            return result.build();
        }
    }
}
