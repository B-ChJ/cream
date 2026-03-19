package com.sparta.cream.domain.payment.controller;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sparta.cream.client.PortOneWebhookVerifier;
import com.sparta.cream.config.PortOneConfig;
import com.sparta.cream.domain.payment.dto.portone.PortOneWebhookRequest;
import com.sparta.cream.domain.payment.dto.request.CompletePaymentRequest;
import com.sparta.cream.domain.payment.dto.request.CreatePaymentRequest;
import com.sparta.cream.domain.payment.dto.request.RefundPaymentRequest;
import com.sparta.cream.domain.payment.dto.response.CompletePaymentResponse;
import com.sparta.cream.domain.payment.dto.response.CreatePaymentResponse;
import com.sparta.cream.domain.payment.dto.response.PaymentConfigResponse;
import com.sparta.cream.domain.payment.dto.response.PaymentDetailsResponse;
import com.sparta.cream.domain.payment.dto.response.RefundPaymentResponse;
import com.sparta.cream.domain.payment.dto.response.YourPaymentListResponse;
import com.sparta.cream.domain.payment.service.PaymentService;
import com.sparta.cream.security.CustomUserDetails;

import lombok.RequiredArgsConstructor;

/**
 * 결제 관련 API 요청을 처리하는 컨트롤러입니다.
 * <p>
 * 결제 사전 준비(Prepare), 결제 검증 및 완료(Complete), 환불(Refund), 결제 정보 조회 등
 * 결제 프로세스와 관련된 HTTP 요청을 처리합니다.
 * </p>
 *
 * @author 변채주
 * @version 1.1
 * @since 2026. 01. 26.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/payments")
public class PaymentController {

	private final PaymentService paymentService;
	private final PortOneConfig portOneConfig;
	private final PortOneWebhookVerifier webhookVerifier;
	private final ObjectMapper objectMapper;

	/**
	 * 프론트엔드 결제창 호출에 필요한 환경 설정 정보를 조회합니다.
	 *
	 * @return Store ID 및 Channel Key를 담은 응답 객체
	 */
	@GetMapping("/config")
	public ResponseEntity<PaymentConfigResponse> getPaymentConfig() {
		return ResponseEntity.ok(new PaymentConfigResponse(portOneConfig.getStoreId(), portOneConfig.getChannelKey()));
	}

	/**
	 * 결제 요청 전, 서버 측 결제 정보를 준비(생성)합니다.
	 * <p>
	 * 클라이언트가 PortOne 결제창을 띄우기 전 호출하며,
	 * 서버 DB에 결제 준비 상태의 Payment를 생성하고 merchantUid를 발급합니다.
	 * </p>
	 *
	 * @param request    결제 준비 요청 데이터 (Trade ID)
	 * @param user      인증된 사용자 정보
	 * @return 발급된 merchantUid 및 결제 정보를 담은 응답 객체
	 */
	@PostMapping("/prepare")
	public ResponseEntity<CreatePaymentResponse> preparePayment(@RequestBody CreatePaymentRequest request,
		@AuthenticationPrincipal CustomUserDetails user) {
		CreatePaymentResponse response = paymentService.prepare(request.getTradeId(), user.getId());

		return ResponseEntity.status(HttpStatus.CREATED).body(response);
	}

	/**
	 * 결제 완료 요청을 검증하고 처리합니다.
	 * <p>
	 * PortOne 결제 완료 후 호출되며, 결제 정보 검증 및 DB 상태 업데이트를 수행합니다.
	 * </p>
	 *
	 * @param paymentId 내부 DB 결제 식별자
	 * @param request   결제 완료 요청 정보 (impUid, merchantUid)
	 * @param user      인증된 사용자 정보 (본인 확인용)
	 * @return 성공 시 200 OK
	 */
	@PostMapping("/{paymentId}/complete")
	public ResponseEntity<CompletePaymentResponse> completePayment(@PathVariable Long paymentId,
		@RequestBody CompletePaymentRequest request,
		@AuthenticationPrincipal CustomUserDetails user) {
		CompletePaymentResponse response = paymentService.complete(paymentId, request, user.getId());
		return ResponseEntity.ok(response);
	}

	/**
	 * 결제를 전액환불 처리합니다.
	 *
	 * @param paymentId 내부 DB 결제 식별자
	 * @param request   환불 요청 정보 (환불 사유 등)
	 * @param user      인증된 사용자 정보
	 * @return 성공 시 200 OK
	 */
	@PostMapping("/{paymentId}/refund")
	public ResponseEntity<RefundPaymentResponse> refundPayment(@PathVariable Long paymentId,
		@RequestBody RefundPaymentRequest request,
		@AuthenticationPrincipal CustomUserDetails user) {
		RefundPaymentResponse response = paymentService.refund(paymentId, request, user.getId());
		return ResponseEntity.ok(response);
	}

	/**
	 * PortOne 웹훅을 수신하여 결제 상태를 복구합니다.
	 * <p>
	 * Svix 기반 서명 검증 후 PAID_FAIL 상태를 자동 복구합니다.
	 * PortOne 콘솔에서 이 URL을 웹훅 엔드포인트로 등록하고,
	 * 발급된 시크릿을 PORTONE_WEBHOOK_SECRET 환경변수에 설정해야 합니다.
	 * </p>
	 *
	 * @param webhookId        Svix 웹훅 식별자 헤더
	 * @param webhookTimestamp Svix 타임스탬프 헤더 (Unix epoch 초)
	 * @param webhookSignature Svix 서명 헤더
	 * @param rawBody          요청 원문 body
	 * @return 200 OK
	 */
	@PostMapping("/webhook")
	public ResponseEntity<Void> webhook(@RequestHeader("webhook-id") String webhookId,
		@RequestHeader("webhook-timestamp") String webhookTimestamp,
		@RequestHeader("webhook-signature") String webhookSignature,
		@RequestBody String rawBody)
		throws Exception {

		webhookVerifier.verify(webhookId, webhookTimestamp, webhookSignature, rawBody);

		PortOneWebhookRequest request = objectMapper.readValue(rawBody, PortOneWebhookRequest.class);
		paymentService.handleWebhook(request);
		return ResponseEntity.ok().build();
	}

	/**
	 * 사용자 본인의 전체 결제 내역을 조회합니다.
	 *
	 * @param user      인증된 사용자 정보
	 * @param pageable  페이지네이션 정보 (페이지 번호, 페이지 크기, 정렬 기준 등)
	 * @return 페이징 처리된 결제 내역 응답 객체
	 */
	@GetMapping
	public ResponseEntity<Page<YourPaymentListResponse>> allPayment(
		@AuthenticationPrincipal CustomUserDetails user,
		@PageableDefault(sort = "paidAt", direction = Sort.Direction.DESC) Pageable pageable) {
		Page<YourPaymentListResponse> response = paymentService.getAllPayment(user.getId(), pageable);
		return ResponseEntity.ok(response);
	}

	/**
	 * 특정 결제의 상세 정보를 조회합니다.
	 *
	 * @param paymentId 조회할 결제의 식별자
	 * @param user      인증된 사용자 정보
	 * @return 결제 상세 정보 응답 객체
	 */
	@GetMapping("/{paymentId}")
	public ResponseEntity<PaymentDetailsResponse> getPaymentDetails(@PathVariable Long paymentId,
		@AuthenticationPrincipal CustomUserDetails user) {
		PaymentDetailsResponse response = paymentService.getDetails(paymentId, user.getId());
		return ResponseEntity.ok(response);
	}
}
