package presentation

import (
	"context"
	"encoding/hex"
	"math"

	"connectrpc.com/connect/v2"
	"google.golang.org/protobuf/types/known/timestamppb"

	"github.com/ug3n/Fresence/protocol/go/chain"
	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1/identityv1connect"
	"github.com/ug3n/Fresence/server/internal/identity/internal/application"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const wholeChain = -1

type AccountHandler struct {
	identityv1connect.UnimplementedAccountServiceHandler
	chain        *application.Chain
	keys         *application.KeyPackages
	provision    *application.Provision
	registration *application.Registration
	address      platform.ClientAddress
}

func (h AccountHandler) CreateAccount(ctx context.Context, req *identityv1.CreateAccountRequest) (*identityv1.CreateAccountResponse, error) {
	id, err := h.chain.CreateAccount(ctx, fromProto(req.GetGenesis()), h.address.Networks(ctx), proofFromProto(req))
	if err != nil {
		return nil, toConnect(err)
	}
	return &identityv1.CreateAccountResponse{AccountId: id}, nil
}

func (h AccountHandler) GetRegistrationChallenge(ctx context.Context, _ *identityv1.GetRegistrationChallengeRequest) (*identityv1.GetRegistrationChallengeResponse, error) {
	c := h.registration.Challenge(h.address.Networks(ctx))
	out := &identityv1.GetRegistrationChallengeResponse{
		Challenge: c.Value, DifficultyBits: c.Pow.Bits, MemoryKib: c.Pow.MemoryKiB, Iterations: c.Pow.Iterations,
		Parallelism: c.Pow.Parallelism, ExpiresAtMs: c.ExpiresAt.UnixMilli(),
	}
	for _, kind := range c.Accepted {
		out.AcceptedKinds = append(out.AcceptedKinds, kindToProto(kind))
	}
	return out, nil
}

func proofFromProto(req *identityv1.CreateAccountRequest) application.Proof {
	switch {
	case req.GetPow() != nil:
		return application.Proof{Kind: application.KindPow, Challenge: req.GetPow().GetChallenge(), Nonce: req.GetPow().GetNonce()}
	case req.GetIntegrity() != nil:
		return application.Proof{Kind: application.KindIntegrity, Token: req.GetIntegrity().GetToken()}
	}
	return application.Proof{Kind: application.KindNone}
}

func kindToProto(kind application.ProofKind) identityv1.RegistrationProofKind {
	switch kind {
	case application.KindIntegrity:
		return identityv1.RegistrationProofKind_REGISTRATION_PROOF_KIND_INTEGRITY
	case application.KindPow:
		return identityv1.RegistrationProofKind_REGISTRATION_PROOF_KIND_POW
	case application.KindNone:
	}
	return identityv1.RegistrationProofKind_REGISTRATION_PROOF_KIND_UNSPECIFIED
}

func (h AccountHandler) AppendLink(ctx context.Context, req *identityv1.AppendLinkRequest) (*identityv1.AppendLinkResponse, error) {
	seq, err := h.chain.AppendLink(ctx, h.address.Networks(ctx), req.GetAccountId(), fromProto(req.GetSignedLink()))
	if err != nil {
		return nil, toConnect(err)
	}
	return &identityv1.AppendLinkResponse{Seq: seq}, nil
}

func (h AccountHandler) GetChain(ctx context.Context, req *identityv1.GetChainRequest) (*identityv1.GetChainResponse, error) {
	after := int64(wholeChain)
	if req.AfterSeq != nil {
		after = int64(min(req.GetAfterSeq(), math.MaxInt64))
	}
	links, erased, err := h.chain.GetChain(ctx, h.address.Networks(ctx), req.GetAccountId(), after)
	if err != nil {
		return nil, toConnect(err)
	}
	out := make([]*identityv1.SignedLink, len(links))
	for i, l := range links {
		out[i] = toProto(l)
	}
	return &identityv1.GetChainResponse{Links: out, Erased: erased}, nil
}

func (h AccountHandler) PublishKeyPackages(ctx context.Context, req *identityv1.PublishKeyPackagesRequest) (*identityv1.PublishKeyPackagesResponse, error) {
	account, device, err := caller(ctx)
	if err != nil {
		return nil, err
	}
	stock, err := h.keys.Publish(ctx, account, device, req.GetKeyPackages(), req.GetLastResortKeyPackage())
	if err != nil {
		return nil, toConnect(err)
	}
	return &identityv1.PublishKeyPackagesResponse{Stock: unsigned(stock)}, nil
}

func (h AccountHandler) DeleteStaleKeyPackages(ctx context.Context, req *identityv1.DeleteStaleKeyPackagesRequest) (*identityv1.DeleteStaleKeyPackagesResponse, error) {
	account, device, err := caller(ctx)
	if err != nil {
		return nil, err
	}
	if req.GetCreatedBefore() == nil {
		return nil, toConnect(application.ErrKeyPackageInvalid)
	}
	deleted, stock, err := h.keys.DeleteStale(ctx, account, device, req.GetCreatedBefore().AsTime())
	if err != nil {
		return nil, toConnect(err)
	}
	return &identityv1.DeleteStaleKeyPackagesResponse{Deleted: unsigned(deleted), Stock: unsigned(stock)}, nil
}

func (h AccountHandler) ClaimKeyPackages(ctx context.Context, req *identityv1.ClaimKeyPackagesRequest) (*identityv1.ClaimKeyPackagesResponse, error) {
	account, device, err := caller(ctx)
	if err != nil {
		return nil, err
	}
	claimed, err := h.keys.Claim(ctx, account, device, req.GetAccountId(), req.GetDeviceIds())
	if err != nil {
		return nil, toConnect(err)
	}
	out := make([]*identityv1.ClaimedKeyPackage, len(claimed))
	for i, c := range claimed {
		out[i] = &identityv1.ClaimedKeyPackage{DeviceId: c.Device, KeyPackage: c.KeyPackage}
	}
	return &identityv1.ClaimKeyPackagesResponse{KeyPackages: out}, nil
}

func (h AccountHandler) SendProvision(ctx context.Context, req *identityv1.SendProvisionRequest) (*identityv1.SendProvisionResponse, error) {
	seq, err := h.provision.Send(ctx, h.address.Networks(ctx), req.GetChannelId(), req.GetMessage())
	if err != nil {
		return nil, toConnect(err)
	}
	return &identityv1.SendProvisionResponse{Seq: unsigned(seq)}, nil
}

func (h AccountHandler) ReceiveProvision(ctx context.Context, req *identityv1.ReceiveProvisionRequest) (*identityv1.ReceiveProvisionResponse, error) {
	messages, now, err := h.provision.Receive(ctx, h.address.Networks(ctx), req.GetChannelId(), int(min(req.GetAfterSeq(), math.MaxInt32)))
	if err != nil {
		return nil, toConnect(err)
	}
	out := make([]*identityv1.ProvisionMessage, len(messages))
	for i, m := range messages {
		out[i] = &identityv1.ProvisionMessage{Seq: unsigned(m.Seq), Message: m.Message}
	}
	return &identityv1.ReceiveProvisionResponse{Messages: out, ServerTime: timestamppb.New(now)}, nil
}

type SessionHandler struct {
	sessions *application.Sessions
	address  platform.ClientAddress
}

func (h SessionHandler) Challenge(ctx context.Context, _ *identityv1.ChallengeRequest) (*identityv1.ChallengeResponse, error) {
	nonce, err := h.sessions.Challenge(ctx, h.address.Networks(ctx))
	if err != nil {
		return nil, toConnect(err)
	}
	return &identityv1.ChallengeResponse{Nonce: nonce}, nil
}

func (h SessionHandler) SignIn(ctx context.Context, req *identityv1.SignInRequest) (*identityv1.SignInResponse, error) {
	session, err := h.sessions.SignIn(ctx, h.address.Networks(ctx), req.GetDeviceId(), req.GetProof(), req.GetSig())
	if err != nil {
		return nil, toConnect(err)
	}
	return &identityv1.SignInResponse{Token: session.Token, ExpiresAt: timestamppb.New(session.Expires), AccountId: session.Account, ServerTime: timestamppb.New(session.Issued)}, nil
}

func AccountRegistration(c *application.Chain, keys *application.KeyPackages, provision *application.Provision, r *application.Registration, address platform.ClientAddress) platform.RPCRegistration {
	return func(s *connect.Server) {
		identityv1connect.RegisterAccountServiceHandler(s, AccountHandler{chain: c, keys: keys, provision: provision, registration: r, address: address})
	}
}

func SessionRegistration(sessions *application.Sessions, address platform.ClientAddress) platform.RPCRegistration {
	return func(s *connect.Server) {
		identityv1connect.RegisterSessionServiceHandler(s, SessionHandler{sessions: sessions, address: address})
	}
}

func unsigned(n int) uint32 { return uint32(min(max(n, 0), math.MaxUint32)) }

func caller(ctx context.Context) (account, device []byte, err error) {
	principal, ok := platform.PrincipalFrom(ctx)
	if !ok {
		return nil, nil, connect.NewError(connect.CodeUnauthenticated, messageUnauthenticated)
	}
	if account, err = hex.DecodeString(principal.Account); err != nil {
		return nil, nil, connect.NewError(connect.CodeInternal, "internal error").WithCause(err)
	}
	if device, err = hex.DecodeString(principal.Device); err != nil {
		return nil, nil, connect.NewError(connect.CodeInternal, "internal error").WithCause(err)
	}
	return account, device, nil
}

func fromProto(l *identityv1.SignedLink) chain.SignedLink {
	return chain.SignedLink{Link: l.GetLink(), Signer: l.GetSigner(), Sig: l.GetSig()}
}

func toProto(l chain.SignedLink) *identityv1.SignedLink {
	return &identityv1.SignedLink{Link: l.Link, Signer: l.Signer, Sig: l.Sig}
}
