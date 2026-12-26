package run.halo.photos.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class ExifExtractorTest {

    private final ExifExtractor extractor = new ExifExtractor();

    @Test
    void extractExifFromEmptyBytesShouldReturnNoData() {
        var result = extractor.extractExif(new byte[0]);
        assertThat(result.hasData()).isFalse();
    }

    @Test
    void extractExifFromNonImageBytesShouldReturnNoData() {
        var result = extractor.extractExif("not an image".getBytes());
        assertThat(result.hasData()).isFalse();
    }

    @Test
    void toPhotoExifWithNoDataShouldReturnNull() {
        var exifData = extractor.extractExif(new byte[0]);
        var photoExif = extractor.toPhotoExif(exifData);
        assertThat(photoExif).isNull();
    }

    @Test
    void shouldReadPngDimensionsWhenExifIsMissing() throws Exception {
        var image = new BufferedImage(3, 2, BufferedImage.TYPE_INT_ARGB);
        var output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);

        var photoExif = extractor.toPhotoExif(extractor.extractExif(output.toByteArray()));

        assertThat(photoExif).isNotNull();
        assertThat(photoExif.getImageWidth()).isEqualTo(3);
        assertThat(photoExif.getImageHeight()).isEqualTo(2);
    }
}
