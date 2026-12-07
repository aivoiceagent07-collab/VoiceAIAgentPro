package com.voiceai.contact.domain.voice.service;

import com.voiceai.contact.domain.voice.client.GroqClient;
import com.voiceai.contact.domain.voice.client.SarvamClient;
import com.voiceai.contact.domain.voice.dto.LlmExtractionResponse;
import com.voiceai.contact.domain.voice.dto.VoiceResponse;
import com.voiceai.contact.domain.voice.model.SessionState;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.web.multipart.MultipartFile;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;

@SpringBootTest(properties = {
    "SARVAM_API_KEY=dummy-sarvam-key-12345",
    "OPENROUTER_API_KEY=mock-openrouter-key"
})
public class AccuracyTest {

    @Autowired
    private DepartmentRoutingService departmentRoutingService;

    @Autowired
    private VoiceService voiceService;

    @Autowired
    private SessionManagerService sessionManagerService;

    @MockBean
    private SarvamClient sarvamClient;

    @MockBean
    private GroqClient groqClient;

    @Test
    public void testDepartmentRoutingAccuracy() {
        assertRoute("पेट में दर्द", "General Physician");
        assertRoute("गैस की समस्या", "General Physician");
        assertRoute("खुजली", "Dermatology");
        assertRoute("सीने में दर्द", "Cardiology");
        assertRoute("घुटने में दर्द", "Orthopedic");
        assertRoute("सिर दर्द", "General Physician");
        assertRoute("बच्चे को बुखार", "Pediatrics");
    }

    private void assertRoute(String input, String expectedDept) {
        DepartmentRoutingService.DepartmentRoutingResult result = departmentRoutingService.routeWithDetails(input);
        assertNotNull(result, "Routing result should not be null for input: " + input);
        assertEquals(expectedDept, result.getDepartment(), "Symptom '" + input + "' was routed incorrectly.");
        assertTrue(result.getConfidence() >= 0.8, "Confidence for symptom '" + input + "' should be high.");
        assertNotEquals("LLM Fallback", result.getLayer(), "Symptom '" + input + "' should be routed deterministically without LLM fallback.");
    }

    @Test
    public void testScenario1_SymptomGP_Suggest_Confirm_GoesToDate() throws Exception {
        String sessionId = "test-scenario-1";
        SessionState state = sessionManagerService.getOrCreateSession(sessionId);
        state.setPatientName("Rahul");
        state.setMode(SessionState.Mode.BOOKING);

        MultipartFile mockFile = Mockito.mock(MultipartFile.class);
        Mockito.when(mockFile.isEmpty()).thenReturn(false);

        // Turn 1: User says symptom "मेरे पेट में दर्द है"
        Mockito.when(sarvamClient.transcribeAudio(any())).thenReturn("मेरे पेट में दर्द है");
        LlmExtractionResponse ext1 = new LlmExtractionResponse();
        ext1.setIntent("PROVIDE_INFO");
        Mockito.when(groqClient.extractGroqEntities(anyString(), anyString(), any(SessionState.class))).thenReturn(ext1);
        Mockito.when(sarvamClient.synthesizeSpeech(anyString())).thenReturn("dummyAudio");

        VoiceResponse resp1 = voiceService.processVoice(mockFile, state.getSessionId());

        assertNull(state.getDepartment());
        assertEquals("General Physician", state.getSuggestedDepartment());
        assertTrue(state.getSuggestedDeptConfidence() >= 0.95);
        assertEquals("department_suggestion", state.getLastAskedField());
        assertTrue(resp1.getText().contains("जनरल फिजिशियन") && resp1.getText().contains("क्या मैं यही विभाग चुनूँ"));

        // Turn 2: User confirms with "हाँ"
        Mockito.when(sarvamClient.transcribeAudio(any())).thenReturn("हाँ");

        VoiceResponse resp2 = voiceService.processVoice(mockFile, state.getSessionId());

        assertEquals("General Physician", state.getDepartment());
        assertNull(state.getSuggestedDepartment());
        assertEquals("date", state.getLastAskedField());
        assertTrue(resp2.getText().contains("किस दिन आना चाहेंगे"));
    }

    @Test
    public void testScenario2_SymptomGP_Suggest_NegateAndCorrection_SetsCardiology() throws Exception {
        String sessionId = "test-scenario-2";
        SessionState state = sessionManagerService.getOrCreateSession(sessionId);
        state.setPatientName("Rahul");
        state.setMode(SessionState.Mode.BOOKING);

        MultipartFile mockFile = Mockito.mock(MultipartFile.class);
        Mockito.when(mockFile.isEmpty()).thenReturn(false);

        // Turn 1: User says symptom "मेरे पेट में दर्द है"
        Mockito.when(sarvamClient.transcribeAudio(any())).thenReturn("मेरे पेट में दर्द है");
        LlmExtractionResponse ext1 = new LlmExtractionResponse();
        ext1.setIntent("PROVIDE_INFO");
        Mockito.when(groqClient.extractGroqEntities(anyString(), anyString(), any(SessionState.class))).thenReturn(ext1);
        Mockito.when(sarvamClient.synthesizeSpeech(anyString())).thenReturn("dummyAudio");

        VoiceResponse resp1 = voiceService.processVoice(mockFile, state.getSessionId());

        assertNull(state.getDepartment());
        assertEquals("General Physician", state.getSuggestedDepartment());
        assertEquals("department_suggestion", state.getLastAskedField());

        // Turn 2: User negates and corrects: "नहीं, कार्डियोलॉजी"
        Mockito.when(sarvamClient.transcribeAudio(any())).thenReturn("नहीं, कार्डियोलॉजी");

        VoiceResponse resp2 = voiceService.processVoice(mockFile, state.getSessionId());

        assertEquals("Cardiology", state.getDepartment());
        assertNull(state.getSuggestedDepartment());
        assertEquals("date", state.getLastAskedField());
        assertTrue(resp2.getText().contains("किस दिन आना चाहेंगे"));
    }

    @Test
    public void testScenario3_SymptomDerm_SuggestsDerm_WaitsForResponse() throws Exception {
        String sessionId = "test-scenario-3";
        SessionState state = sessionManagerService.getOrCreateSession(sessionId);
        state.setPatientName("Rahul");
        state.setMode(SessionState.Mode.BOOKING);

        MultipartFile mockFile = Mockito.mock(MultipartFile.class);
        Mockito.when(mockFile.isEmpty()).thenReturn(false);

        // Turn 1: User says "मुझे त्वचा की समस्या है"
        Mockito.when(sarvamClient.transcribeAudio(any())).thenReturn("मुझे त्वचा की समस्या है");
        LlmExtractionResponse ext1 = new LlmExtractionResponse();
        ext1.setIntent("PROVIDE_INFO");
        Mockito.when(groqClient.extractGroqEntities(anyString(), anyString(), any(SessionState.class))).thenReturn(ext1);
        Mockito.when(sarvamClient.synthesizeSpeech(anyString())).thenReturn("dummyAudio");

        VoiceResponse resp1 = voiceService.processVoice(mockFile, state.getSessionId());

        assertNull(state.getDepartment());
        assertEquals("Dermatology", state.getSuggestedDepartment());
        assertEquals("department_suggestion", state.getLastAskedField());
        assertTrue(resp1.getText().contains("डर्मेटोलॉजी") && resp1.getText().contains("क्या मैं यही विभाग चुनूँ"));
    }

    @Test
    public void testScenario4_DirectExplicitCardiology_SetsCardiologyDirectly() throws Exception {
        String sessionId = "test-scenario-4";
        SessionState state = sessionManagerService.getOrCreateSession(sessionId);
        state.setPatientName("Rahul");
        state.setMode(SessionState.Mode.BOOKING);

        MultipartFile mockFile = Mockito.mock(MultipartFile.class);
        Mockito.when(mockFile.isEmpty()).thenReturn(false);

        // Turn 1: User says "मुझे कार्डियोलॉजी में दिखाना है"
        Mockito.when(sarvamClient.transcribeAudio(any())).thenReturn("मुझे कार्डियोलॉजी में दिखाना है");
        LlmExtractionResponse ext1 = new LlmExtractionResponse();
        ext1.setIntent("PROVIDE_INFO");
        Mockito.when(groqClient.extractGroqEntities(anyString(), anyString(), any(SessionState.class))).thenReturn(ext1);
        Mockito.when(sarvamClient.synthesizeSpeech(anyString())).thenReturn("dummyAudio");

        VoiceResponse resp1 = voiceService.processVoice(mockFile, state.getSessionId());

        // Assert department is immediately set to Cardiology, suggested department is cleared or never set
        assertEquals("Cardiology", state.getDepartment());
        assertNull(state.getSuggestedDepartment());
        assertEquals("date", state.getLastAskedField());
        assertTrue(resp1.getText().contains("किस दिन आना चाहेंगे"));
    }

    @Test
    public void testSymptomDoesNotTriggerOutOfScope() throws Exception {
        String sessionId = "test-scope-symptom";
        SessionState state = sessionManagerService.getOrCreateSession(sessionId);
        state.setPatientName("Rahul");
        state.setMode(SessionState.Mode.BOOKING);

        MultipartFile mockFile = Mockito.mock(MultipartFile.class);
        Mockito.when(mockFile.isEmpty()).thenReturn(false);

        Mockito.when(sarvamClient.transcribeAudio(any())).thenReturn("मेरे पेट में दर्द है");
        
        LlmExtractionResponse ext = new LlmExtractionResponse();
        ext.setIntent("PROVIDE_INFO");
        ext.setIsOutOfScope(true);
        Mockito.when(groqClient.extractGroqEntities(anyString(), anyString(), any(SessionState.class))).thenReturn(ext);
        Mockito.when(sarvamClient.synthesizeSpeech(anyString())).thenReturn("dummyAudio");

        VoiceResponse response = voiceService.processVoice(mockFile, state.getSessionId());

        assertEquals("General Physician", state.getSuggestedDepartment());
        assertEquals("department_suggestion", state.getLastAskedField());
        assertTrue(response.getText().contains("जनरल फिजिशियन"));
    }

    @Test
    public void testFillerDoesNotBecomeDepartment() throws Exception {
        String sessionId = "test-filler-dept";
        SessionState state = sessionManagerService.getOrCreateSession(sessionId);
        state.setPatientName("Rahul");
        state.setLastAskedField("department");
        state.setMode(SessionState.Mode.BOOKING);

        MultipartFile mockFile = Mockito.mock(MultipartFile.class);
        Mockito.when(mockFile.isEmpty()).thenReturn(false);

        for (String filler : java.util.List.of("ठीक है", "हाँ", "नहीं", "टेस्ट", "नमस्ते", "ओके")) {
            Mockito.when(sarvamClient.transcribeAudio(any())).thenReturn(filler);
            LlmExtractionResponse ext = new LlmExtractionResponse();
            ext.setIntent("PROVIDE_INFO");
            ext.setDepartment(filler);
            Mockito.when(groqClient.extractGroqEntities(anyString(), anyString(), any(SessionState.class))).thenReturn(ext);
            Mockito.when(sarvamClient.synthesizeSpeech(anyString())).thenReturn("dummyAudio");

            voiceService.processVoice(mockFile, state.getSessionId());

            assertNotEquals(filler, state.getDepartment());
            assertNull(state.getDepartment());
        }
    }

    @Test
    public void testConfirmationBlockedWithMissingSlots() throws Exception {
        String sessionId = "test-missing-slots";
        SessionState state = sessionManagerService.getOrCreateSession(sessionId);
        
        state.setPatientName("Rahul");
        state.setDepartment("Orthopedic");
        state.setDate(null);
        state.setTime(java.time.LocalTime.of(10, 0));
        state.setMode(SessionState.Mode.BOOKING);

        MultipartFile mockFile = Mockito.mock(MultipartFile.class);
        Mockito.when(mockFile.isEmpty()).thenReturn(false);

        Mockito.when(sarvamClient.transcribeAudio(any())).thenReturn("हाँ");
        LlmExtractionResponse ext = new LlmExtractionResponse();
        ext.setIntent("CONTINUE");
        Mockito.when(groqClient.extractGroqEntities(anyString(), anyString(), any(SessionState.class))).thenReturn(ext);
        Mockito.when(sarvamClient.synthesizeSpeech(anyString())).thenReturn("dummyAudio");

        VoiceResponse response = voiceService.processVoice(mockFile, state.getSessionId());

        assertNotEquals(SessionState.Mode.CONFIRMATION, state.getMode());
        assertEquals(SessionState.Mode.BOOKING, state.getMode());
        assertFalse(response.getText().contains("कन्फर्म"));
    }

    @Test
    public void testPastDateClearsDateSlot() throws Exception {
        String sessionId = "test-past-date";
        SessionState state = sessionManagerService.getOrCreateSession(sessionId);
        state.setPatientName("Rahul");
        state.setDepartment("Orthopedic");
        state.setDate("2026-06-15");
        state.setTime(java.time.LocalTime.of(10, 0));
        state.setLastAskedField("date");
        state.setMode(SessionState.Mode.BOOKING);

        MultipartFile mockFile = Mockito.mock(MultipartFile.class);
        Mockito.when(mockFile.isEmpty()).thenReturn(false);

        Mockito.when(sarvamClient.transcribeAudio(any())).thenReturn("2020-01-01");
        LlmExtractionResponse ext = new LlmExtractionResponse();
        ext.setIntent("PROVIDE_INFO");
        ext.setDate("2020-01-01");
        Mockito.when(groqClient.extractGroqEntities(anyString(), anyString(), any(SessionState.class))).thenReturn(ext);
        Mockito.when(sarvamClient.synthesizeSpeech(anyString())).thenReturn("dummyAudio");

        VoiceResponse response = voiceService.processVoice(mockFile, state.getSessionId());

        assertNull(state.getDate());
        assertNotEquals(SessionState.Mode.CONFIRMATION, state.getMode());
        assertEquals(SessionState.Mode.BOOKING, state.getMode());
    }

    @Test
    public void testDepartmentSynonymCardiologist() throws Exception {
        String sessionId = "test-synonym-cardiologist";
        SessionState state = sessionManagerService.getOrCreateSession(sessionId);
        state.setPatientName("Rahul");
        state.setMode(SessionState.Mode.BOOKING);
        state.setLastAskedField("department");

        MultipartFile mockFile = Mockito.mock(MultipartFile.class);
        Mockito.when(mockFile.isEmpty()).thenReturn(false);

        Mockito.when(sarvamClient.transcribeAudio(any())).thenReturn("Cardiologist");
        LlmExtractionResponse ext = new LlmExtractionResponse();
        ext.setIntent("PROVIDE_INFO");
        ext.setDepartment("Cardiologist");
        Mockito.when(groqClient.extractGroqEntities(anyString(), anyString(), any(SessionState.class))).thenReturn(ext);
        Mockito.when(sarvamClient.synthesizeSpeech(anyString())).thenReturn("dummyAudio");

        VoiceResponse response = voiceService.processVoice(mockFile, state.getSessionId());

        assertEquals("Cardiology", state.getDepartment());
        assertEquals("date", state.getLastAskedField());
    }

    @Test
    public void testColloquialHeartDoctorHindi() throws Exception {
        String sessionId = "test-colloquial-heart-doctor";
        SessionState state = sessionManagerService.getOrCreateSession(sessionId);
        state.setPatientName("Rahul");
        state.setMode(SessionState.Mode.BOOKING);
        state.setLastAskedField("department");

        MultipartFile mockFile = Mockito.mock(MultipartFile.class);
        Mockito.when(mockFile.isEmpty()).thenReturn(false);

        Mockito.when(sarvamClient.transcribeAudio(any())).thenReturn("दिल के डॉक्टर");
        LlmExtractionResponse ext = new LlmExtractionResponse();
        ext.setIntent("PROVIDE_INFO");
        ext.setDepartment("दिल के डॉक्टर");
        Mockito.when(groqClient.extractGroqEntities(anyString(), anyString(), any(SessionState.class))).thenReturn(ext);
        Mockito.when(sarvamClient.synthesizeSpeech(anyString())).thenReturn("dummyAudio");

        VoiceResponse response = voiceService.processVoice(mockFile, state.getSessionId());

        assertEquals("Cardiology", state.getDepartment());
        assertEquals("date", state.getLastAskedField());
    }

    @Test
    public void testAvailabilityConflictAlert() throws Exception {
        String sessionId = "test-availability-conflict";
        SessionState state = sessionManagerService.getOrCreateSession(sessionId);
        state.setPatientName("Rahul");
        state.setDepartment("Cardiology");
        // Friday is a day for Dr. Nair (11:00 to 15:00)
        state.setDate("2027-06-11"); // Friday
        state.setMode(SessionState.Mode.BOOKING);
        state.setLastAskedField("time");

        MultipartFile mockFile = Mockito.mock(MultipartFile.class);
        Mockito.when(mockFile.isEmpty()).thenReturn(false);

        Mockito.when(sarvamClient.transcribeAudio(any())).thenReturn("सुबह 10 बजे");
        LlmExtractionResponse ext = new LlmExtractionResponse();
        ext.setIntent("PROVIDE_INFO");
        ext.setTime("10:00 AM");
        Mockito.when(groqClient.extractGroqEntities(anyString(), anyString(), any(SessionState.class))).thenReturn(ext);
        Mockito.when(sarvamClient.synthesizeSpeech(anyString())).thenReturn("dummyAudio");

        VoiceResponse response = voiceService.processVoice(mockFile, state.getSessionId());

        assertNull(state.getTime());
        assertEquals("time", state.getLastAskedField());
        assertTrue(response.getText().contains("राहुल जी"));
        assertTrue(response.getText().contains("डॉक्टर नायर"));
        assertTrue(response.getText().contains("सुबह 11 बजे"));
        assertTrue(response.getText().contains("दोपहर 3 बजे"));
    }

    @Test
    public void testAvailabilityLimitAcceptance() throws Exception {
        String sessionId = "test-availability-limit";
        SessionState state = sessionManagerService.getOrCreateSession(sessionId);
        state.setPatientName("Rahul");
        state.setDepartment("Cardiology");
        state.setDate("2027-06-11"); // Friday
        state.setMode(SessionState.Mode.BOOKING);
        state.setLastAskedField("time");

        MultipartFile mockFile = Mockito.mock(MultipartFile.class);
        Mockito.when(mockFile.isEmpty()).thenReturn(false);

        Mockito.when(sarvamClient.transcribeAudio(any())).thenReturn("3:00 PM");
        LlmExtractionResponse ext = new LlmExtractionResponse();
        ext.setIntent("PROVIDE_INFO");
        ext.setTime("15:00");
        Mockito.when(groqClient.extractGroqEntities(anyString(), anyString(), any(SessionState.class))).thenReturn(ext);
        Mockito.when(sarvamClient.synthesizeSpeech(anyString())).thenReturn("dummyAudio");

        VoiceResponse response = voiceService.processVoice(mockFile, state.getSessionId());

        assertEquals(java.time.LocalTime.of(15, 0), state.getTime());
        assertEquals(SessionState.Mode.CONFIRMATION, state.getMode());
        assertTrue(response.getText().contains("क्या मैं इसे कन्फर्म कर दूँ"));
    }

    @Test
    public void testBookingSuccessIncludesName() throws Exception {
        String sessionId = "test-booking-success";
        SessionState state = sessionManagerService.getOrCreateSession(sessionId);
        state.setPatientName("Rahul");
        state.setDepartment("Cardiology");
        state.setDate("2027-06-11");
        state.setTime(java.time.LocalTime.of(12, 0));
        state.setAssignedDoctor("Dr. Nair");
        state.setMode(SessionState.Mode.CONFIRMATION);
        state.setLastAskedField("confirmation");

        MultipartFile mockFile = Mockito.mock(MultipartFile.class);
        Mockito.when(mockFile.isEmpty()).thenReturn(false);

        Mockito.when(sarvamClient.transcribeAudio(any())).thenReturn("हाँ");
        LlmExtractionResponse ext = new LlmExtractionResponse();
        ext.setIntent("CONTINUE");
        Mockito.when(groqClient.extractGroqEntities(anyString(), anyString(), any(SessionState.class))).thenReturn(ext);
        Mockito.when(sarvamClient.synthesizeSpeech(anyString())).thenReturn("dummyAudio");

        VoiceResponse response = voiceService.processVoice(mockFile, state.getSessionId());

        assertTrue(state.isConfirmed());
        assertEquals(SessionState.Mode.POST_CONFIRM, state.getMode());
        assertTrue(response.getText().contains("धन्यवाद राहुल जी"));
    }

    @Test
    public void testExpandedSymptomRouting_LegPain() throws Exception {
        String sessionId = "test-symptom-legpain";
        SessionState state = sessionManagerService.getOrCreateSession(sessionId);
        state.setPatientName("Shardul");
        state.setMode(SessionState.Mode.BOOKING);
        state.setLastAskedField("department");

        MultipartFile mockFile = Mockito.mock(MultipartFile.class);
        Mockito.when(mockFile.isEmpty()).thenReturn(false);

        Mockito.when(sarvamClient.transcribeAudio(any())).thenReturn("मेरे पैर में दर्द है");
        LlmExtractionResponse ext = new LlmExtractionResponse();
        ext.setIntent("PROVIDE_INFO");
        Mockito.when(groqClient.extractGroqEntities(anyString(), anyString(), any(SessionState.class))).thenReturn(ext);
        Mockito.when(sarvamClient.synthesizeSpeech(anyString())).thenReturn("dummyAudio");

        VoiceResponse response = voiceService.processVoice(mockFile, state.getSessionId());

        assertNull(state.getDepartment());
        assertEquals("Orthopedic", state.getSuggestedDepartment());
        assertEquals("department_suggestion", state.getLastAskedField());
        assertTrue(response.getText().contains("ऑर्थोपेडिक"));
    }

    @Test
    public void testExpandedSymptomRouting_Vomiting() throws Exception {
        String sessionId = "test-symptom-vomiting";
        SessionState state = sessionManagerService.getOrCreateSession(sessionId);
        state.setPatientName("Shardul");
        state.setMode(SessionState.Mode.BOOKING);
        state.setLastAskedField("department");

        MultipartFile mockFile = Mockito.mock(MultipartFile.class);
        Mockito.when(mockFile.isEmpty()).thenReturn(false);

        Mockito.when(sarvamClient.transcribeAudio(any())).thenReturn("मुझे उल्टी हो रही है");
        LlmExtractionResponse ext = new LlmExtractionResponse();
        ext.setIntent("PROVIDE_INFO");
        Mockito.when(groqClient.extractGroqEntities(anyString(), anyString(), any(SessionState.class))).thenReturn(ext);
        Mockito.when(sarvamClient.synthesizeSpeech(anyString())).thenReturn("dummyAudio");

        VoiceResponse response = voiceService.processVoice(mockFile, state.getSessionId());

        assertNull(state.getDepartment());
        assertEquals("General Physician", state.getSuggestedDepartment());
        assertEquals("department_suggestion", state.getLastAskedField());
        assertTrue(response.getText().contains("जनरल फिजिशियन"));
    }

    @Test
    public void testExpandedSymptomRouting_Headache() throws Exception {
        String sessionId = "test-symptom-headache";
        SessionState state = sessionManagerService.getOrCreateSession(sessionId);
        state.setPatientName("Shardul");
        state.setMode(SessionState.Mode.BOOKING);
        state.setLastAskedField("department");

        MultipartFile mockFile = Mockito.mock(MultipartFile.class);
        Mockito.when(mockFile.isEmpty()).thenReturn(false);

        Mockito.when(sarvamClient.transcribeAudio(any())).thenReturn("मेरे सिर में दर्द है");
        LlmExtractionResponse ext = new LlmExtractionResponse();
        ext.setIntent("PROVIDE_INFO");
        Mockito.when(groqClient.extractGroqEntities(anyString(), anyString(), any(SessionState.class))).thenReturn(ext);
        Mockito.when(sarvamClient.synthesizeSpeech(anyString())).thenReturn("dummyAudio");

        VoiceResponse response = voiceService.processVoice(mockFile, state.getSessionId());

        assertNull(state.getDepartment());
        assertEquals("General Physician", state.getSuggestedDepartment());
        assertEquals("department_suggestion", state.getLastAskedField());
        assertTrue(response.getText().contains("जनरल फिजिशियन"));
    }

    @Test
    public void testDynamicGreeting_TimeAware() throws Exception {
        String sessionId = "test-dynamic-greeting";
        SessionState state = sessionManagerService.getOrCreateSession(sessionId);
        state.setPatientName("Shardul");
        
        // Call processVoice with empty/null audio to trigger greeting
        Mockito.when(sarvamClient.synthesizeSpeech(anyString())).thenReturn("dummyAudio");
        
        VoiceResponse response = voiceService.processVoice(null, state.getSessionId());
        
        // Assert that the response contains the personalized greeting with Shardul and one of the greeting words
        assertTrue(response.getText().contains("शार्दुल जी"));
        assertTrue(response.getText().contains("मैं आपकी क्या मदद कर सकती हूँ"));
        
        // Also assert greeting done
        assertTrue(state.isGreetingDone());
    }

    // ─────────────────────────────────────────────────────────────
    // STT Safety Regression Tests
    // ─────────────────────────────────────────────────────────────

    /**
     * Test 1: Valid STT transcript → normal booking flow proceeds.
     */
    @Test
    public void testSttSafety_ValidTranscript_NormalFlow() throws Exception {
        String sessionId = "stt-safety-1";
        SessionState state = sessionManagerService.getOrCreateSession(sessionId);
        state.setGreetingDone(true);
        state.setMode(SessionState.Mode.BOOKING);

        MultipartFile mockFile = Mockito.mock(MultipartFile.class);
        Mockito.when(mockFile.isEmpty()).thenReturn(false);
        Mockito.when(mockFile.getSize()).thenReturn(12345L);
        Mockito.when(mockFile.getContentType()).thenReturn("audio/webm");
        Mockito.when(mockFile.getOriginalFilename()).thenReturn("audio.webm");

        Mockito.when(sarvamClient.transcribeAudio(any())).thenReturn("मेरा नाम राहुल है");
        LlmExtractionResponse ext = new LlmExtractionResponse();
        ext.setIntent("PROVIDE_INFO");
        ext.setName("Rahul");
        Mockito.when(groqClient.extractGroqEntities(anyString(), anyString(), any(SessionState.class))).thenReturn(ext);
        Mockito.when(groqClient.generateGroqResponse(anyString())).thenReturn("ठीक है");
        Mockito.when(sarvamClient.synthesizeSpeech(anyString())).thenReturn("dummyAudio");

        VoiceResponse response = voiceService.processVoice(mockFile, state.getSessionId());

        // Booking flow must have been invoked — response is not a retry message
        assertNotNull(response);
        assertFalse(response.getText().contains("दोबारा बोलें"), "Valid transcript should NOT trigger retry");
        assertFalse(response.getText().contains("फिर से प्रयास"), "Valid transcript should NOT trigger retry");
    }

    /**
     * Test 2: STT throws exception (timeout) → retry response returned, state unchanged.
     */
    @Test
    public void testSttSafety_SttException_ReturnsRetry_StateUnchanged() throws Exception {
        String sessionId = "stt-safety-2";
        SessionState state = sessionManagerService.getOrCreateSession(sessionId);
        state.setGreetingDone(true);
        state.setMode(SessionState.Mode.BOOKING);
        state.setPatientName("Priya");
        String originalDept = state.getDepartment();
        String originalDate = state.getDate();

        MultipartFile mockFile = Mockito.mock(MultipartFile.class);
        Mockito.when(mockFile.isEmpty()).thenReturn(false);
        Mockito.when(mockFile.getSize()).thenReturn(5000L);
        Mockito.when(mockFile.getContentType()).thenReturn("audio/webm");
        Mockito.when(mockFile.getOriginalFilename()).thenReturn("audio.webm");

        // STT throws — simulates network timeout
        Mockito.when(sarvamClient.transcribeAudio(any())).thenThrow(new RuntimeException("Connection timed out"));
        Mockito.when(sarvamClient.synthesizeSpeech(anyString())).thenReturn("dummyAudio");

        VoiceResponse response = voiceService.processVoice(mockFile, state.getSessionId());

        // Must return retry response
        assertTrue(response.getText().contains("दोबारा बोलें") || response.getText().contains("फिर से"),
                "STT timeout must return retry response");

        // State must be completely unchanged
        assertEquals("Priya", state.getPatientName(), "Patient name must not change after STT failure");
        assertEquals(originalDept, state.getDepartment(), "Department must not change after STT failure");
        assertEquals(originalDate, state.getDate(), "Date must not change after STT failure");
        assertFalse(response.isEndCall(), "STT failure must not end the call");
    }

    /**
     * Test 3: STT returns null → retry response, state unchanged.
     */
    @Test
    public void testSttSafety_NullTranscript_ReturnsRetry_StateUnchanged() throws Exception {
        String sessionId = "stt-safety-3";
        SessionState state = sessionManagerService.getOrCreateSession(sessionId);
        state.setGreetingDone(true);
        state.setMode(SessionState.Mode.BOOKING);
        state.setPatientName("Amit");
        state.setDepartment("Cardiology");

        MultipartFile mockFile = Mockito.mock(MultipartFile.class);
        Mockito.when(mockFile.isEmpty()).thenReturn(false);
        Mockito.when(mockFile.getSize()).thenReturn(0L);
        Mockito.when(mockFile.getContentType()).thenReturn("audio/wav");
        Mockito.when(mockFile.getOriginalFilename()).thenReturn("audio.wav");

        Mockito.when(sarvamClient.transcribeAudio(any())).thenReturn(null);
        Mockito.when(sarvamClient.synthesizeSpeech(anyString())).thenReturn("dummyAudio");

        VoiceResponse response = voiceService.processVoice(mockFile, state.getSessionId());

        assertTrue(response.getText().contains("सुनाई नहीं") || response.getText().contains("दोबारा बोलें") || response.getText().contains("फिर से"),
                "Null transcript must return retry response");
        assertEquals("Amit", state.getPatientName(), "Patient name must not change after null transcript");
        assertEquals("Cardiology", state.getDepartment(), "Department must not change after null transcript");
    }

    /**
     * Test 4: STT returns empty string → retry response, state unchanged.
     */
    @Test
    public void testSttSafety_EmptyTranscript_ReturnsRetry_StateUnchanged() throws Exception {
        String sessionId = "stt-safety-4";
        SessionState state = sessionManagerService.getOrCreateSession(sessionId);
        state.setGreetingDone(true);
        state.setMode(SessionState.Mode.BOOKING);
        state.setPatientName("Neha");
        state.setDepartment("Dermatology");
        state.setDate("2026-06-20");

        MultipartFile mockFile = Mockito.mock(MultipartFile.class);
        Mockito.when(mockFile.isEmpty()).thenReturn(false);
        Mockito.when(mockFile.getSize()).thenReturn(10L);
        Mockito.when(mockFile.getContentType()).thenReturn("audio/mp4");
        Mockito.when(mockFile.getOriginalFilename()).thenReturn("audio.mp4");

        Mockito.when(sarvamClient.transcribeAudio(any())).thenReturn("   "); // whitespace only
        Mockito.when(sarvamClient.synthesizeSpeech(anyString())).thenReturn("dummyAudio");

        VoiceResponse response = voiceService.processVoice(mockFile, state.getSessionId());

        assertTrue(response.getText().contains("सुनाई नहीं") || response.getText().contains("दोबारा बोलें") || response.getText().contains("फिर से"),
                "Empty/whitespace transcript must return retry response");
        assertEquals("Neha", state.getPatientName(), "State must not change after empty transcript");
        assertEquals("Dermatology", state.getDepartment(), "Department must not change after empty transcript");
        assertEquals("2026-06-20", state.getDate(), "Date must not change after empty transcript");
    }

    /**
     * Test 5: Transcript = "नमस्ते, यह एक टेस्ट है।" → rejected, no state transition, no slot extraction.
     */
    @Test
    public void testSttSafety_PlaceholderTranscript_RejectedNoStateTransition() throws Exception {
        String sessionId = "stt-safety-5";
        SessionState state = sessionManagerService.getOrCreateSession(sessionId);
        state.setGreetingDone(true);
        state.setMode(SessionState.Mode.BOOKING);
        state.setPatientName("Vikram");
        String snapshotDept = state.getDepartment();
        String snapshotDate = state.getDate();
        String snapshotLastAsked = state.getLastAskedField();

        MultipartFile mockFile = Mockito.mock(MultipartFile.class);
        Mockito.when(mockFile.isEmpty()).thenReturn(false);
        Mockito.when(mockFile.getSize()).thenReturn(1024L);
        Mockito.when(mockFile.getContentType()).thenReturn("audio/webm");
        Mockito.when(mockFile.getOriginalFilename()).thenReturn("audio.webm");

        // The bug: STT was returning this fabricated string via fallback
        Mockito.when(sarvamClient.transcribeAudio(any())).thenReturn("नमस्ते, यह एक टेस्ट है।");
        Mockito.when(sarvamClient.synthesizeSpeech(anyString())).thenReturn("dummyAudio");

        VoiceResponse response = voiceService.processVoice(mockFile, state.getSessionId());

        // Must be rejected with retry response
        assertTrue(response.getText().contains("दोबारा बोलें") || response.getText().contains("स्पष्ट नहीं"),
                "Placeholder transcript must return retry response");

        // No state must have changed
        assertEquals("Vikram", state.getPatientName(), "Name must not change after placeholder transcript");
        assertEquals(snapshotDept, state.getDepartment(), "Department must not change after placeholder transcript");
        assertEquals(snapshotDate, state.getDate(), "Date must not change after placeholder transcript");
        assertEquals(snapshotLastAsked, state.getLastAskedField(), "LastAskedField must not change after placeholder transcript");
        assertFalse(response.isEndCall(), "Placeholder transcript must not end the call");

        // Groq must NOT have been called
        Mockito.verify(groqClient, Mockito.never()).extractGroqEntities(anyString(), anyString(), any(SessionState.class));
        Mockito.verify(groqClient, Mockito.never()).generateGroqResponse(anyString());
    }
}
