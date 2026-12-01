// Build against the preserved Linux checkout. Only the DSP/framer functions are used.
#define main linux_preprocess_program
#define running linux_preprocess_running
#include "preprocess.c"
#undef main
#undef running
#define main linux_framer_program
#define running linux_framer_running
#include "framer.c"
#undef main
#undef running

int main(int argc, char **argv)
{
    if (argc != 3) return 2;
    unsigned rate = (unsigned)strtoul(argv[1], NULL, 10);
    unsigned channels = (unsigned)strtoul(argv[2], NULL, 10);
    if (rate < 8000 || rate > 192000 || channels < 1 || channels > 2) return 2;

    resampler_t *r = create_resampler(rate, YAMNET_SAMPLE_RATE);
    framer_t *f = create_framer(YAMNET_FRAME_SAMPLES, YAMNET_HOP_SAMPLES);
    if (!r || !f) return 1;
    uint8_t pcm[4096 * 2 * 2];
    float mono[4096], output[AER_PCM_MAX_SAMPLES], frame[YAMNET_FRAME_SAMPLES];
    size_t count;
    while ((count = fread(pcm, channels * 2, 4096, stdin)) != 0) {
        convert_to_mono_f32(pcm, count, SAMPLE_S16_LE, channels, mono);
        size_t out = resample(r, mono, count, output, AER_PCM_MAX_SAMPLES);
        add_samples_to_buffer(f, output, out);
        while (get_frame(f, frame)) {
            float db = level_dbfs(frame, YAMNET_FRAME_SAMPLES);
            if (fwrite(&db, sizeof(float), 1, stdout) != 1 ||
                fwrite(frame, sizeof(float), YAMNET_FRAME_SAMPLES, stdout) != YAMNET_FRAME_SAMPLES) return 1;
        }
    }
    free(f->buffer);
    free(f);
    free_resampler(r);
    return ferror(stdin) || fflush(stdout) == EOF;
}
